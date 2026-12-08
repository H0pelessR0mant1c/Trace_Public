"""Fine-tunes the cleanup model on {input, target} pairs in the app's exact prompt format (llm_lib.prompt); loss on
the answer only. LoRA (default) or full fine-tune (--full). Scores on the test set at the end with eval_hf.
usage: train.py <base-dir> <data-dir with train/val.jsonl> <out-dir> [--epochs 1] [--lr 2e-4] [--full] [--limit N]"""
import argparse
import json
import math
import os
import random
import sys
import time

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from llm_lib import END, prompt  # noqa: E402
from rules import wrap  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("base"); ap.add_argument("data"); ap.add_argument("out")
ap.add_argument("--epochs", type=float, default=1.0)
ap.add_argument("--lr", type=float, default=2e-4)
ap.add_argument("--full", action="store_true")
ap.add_argument("--rank", type=int, default=64)
ap.add_argument("--tokens", type=int, default=12000, help="tokens per micro-batch (padded)")
ap.add_argument("--accum", type=int, default=2)
ap.add_argument("--limit", type=int, default=0)
ap.add_argument("--seed", type=int, default=1)
ap.add_argument("--no-think-share", type=float, default=0.0, help="share of examples without ' /no_think' (Qwen3.5 style)")
ap.add_argument("--shared-prefix", action="store_true",
                help="run the constant prompt prefix (system prompt + user opener) once per batch without gradients, "
                     "like the app's KV-cache reuse; ~4x faster, gradients then flow only through the transcript and answer")
a = ap.parse_args()
torch.manual_seed(a.seed); rng = random.Random(a.seed)

tok = AutoTokenizer.from_pretrained(a.base)
model = AutoModelForCausalLM.from_pretrained(a.base, dtype=torch.bfloat16, use_kernels=False).cuda()
if not a.shared_prefix:
    model.gradient_checkpointing_enable()
    model.config.use_cache = False
if a.full:
    params = [p for p in model.parameters()]
else:
    from peft import LoraConfig, get_peft_model
    model.enable_input_require_grads()
    model = get_peft_model(model, LoraConfig(r=a.rank, lora_alpha=a.rank, lora_dropout=0.05, task_type="CAUSAL_LM",
                                             target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"]))
    params = [p for p in model.parameters() if p.requires_grad]
    model.print_trainable_parameters()


# The app tokenizes the constant prefix (up to the user's text) and the rest separately (trace_llm.cpp): do the same.
PREFIX = prompt("\x00").split(wrap("\x00"))[0]
PRE_IDS = tok(PREFIX, add_special_tokens=False)["input_ids"]


def encode(r):
    full = prompt(r["input"], no_think=rng.random() >= a.no_think_share)
    assert full.startswith(PREFIX)
    p = tok(full[len(PREFIX):], add_special_tokens=False)["input_ids"]
    if not a.shared_prefix:
        p = PRE_IDS + p
    t = tok(r["target"] + END + "\n", add_special_tokens=False)["input_ids"]
    return p + t, len(p)


def load(name):
    rows = [json.loads(l) for l in open(os.path.join(a.data, name), encoding="utf-8")]
    return rows[:a.limit] if a.limit and name == "train.jsonl" else rows


def batches(rows, shuffle):
    enc = [encode(r) for r in rows]
    order = sorted(range(len(enc)), key=lambda i: len(enc[i][0]))
    out, cur, mx = [], [], 0
    for i in order:
        L = len(enc[i][0])
        if cur and max(mx, L) * (len(cur) + 1) > a.tokens:
            out.append(cur); cur, mx = [], 0
        cur.append(i); mx = max(mx, L)
    if cur:
        out.append(cur)
    if shuffle:
        rng.shuffle(out)
    for b in out:
        L = max(len(enc[i][0]) for i in b)
        ids = torch.full((len(b), L), tok.pad_token_id); lab = torch.full((len(b), L), -100); att = torch.zeros((len(b), L), dtype=torch.long)
        for k, i in enumerate(b):
            x, pl = enc[i]
            ids[k, :len(x)] = torch.tensor(x); att[k, :len(x)] = 1
            lab[k, pl:len(x)] = torch.tensor(x[pl:])
        yield ids.cuda(), att.cuda(), lab.cuda()


def loss_of(ids, att, lab):
    # Logits only where there is a label (the answer): the full 151k-vocab logits for the prompt don't fit in 12 GB.
    base = model.get_base_model() if hasattr(model, "get_base_model") else model
    if a.shared_prefix:
        with torch.no_grad():
            cache = base.model(input_ids=torch.tensor([PRE_IDS], device="cuda"), use_cache=True).past_key_values
        cache.batch_repeat_interleave(ids.size(0))
        P = len(PRE_IDS)
        full_att = torch.cat([torch.ones((ids.size(0), P), dtype=att.dtype, device="cuda"), att], 1)
        pos = torch.arange(P, P + ids.size(1), device="cuda").unsqueeze(0).expand(ids.size(0), -1)
        h = base.model(input_ids=ids, attention_mask=full_att, past_key_values=cache, position_ids=pos,
                       use_cache=True).last_hidden_state[:, :-1]
    else:
        h = base.model(input_ids=ids, attention_mask=att).last_hidden_state[:, :-1]
    tgt = lab[:, 1:]
    m = tgt != -100
    logits = base.lm_head(h[m]).float()
    return torch.nn.functional.cross_entropy(logits, tgt[m])


@torch.no_grad()
def val_loss(rows):
    model.eval(); tot = n = 0
    for ids, att, lab in batches(rows, False):
        k = (lab[:, 1:] != -100).sum().item()
        tot += loss_of(ids, att, lab).item() * k; n += k
    model.train()
    return tot / n


train, val = load("train.jsonl"), load("val.jsonl")[:1500]
n_batches = sum(1 for _ in batches(train, False))
steps = math.ceil(n_batches * a.epochs / a.accum)
opt = torch.optim.AdamW(params, lr=a.lr, weight_decay=0.0, betas=(0.9, 0.99), fused=True)
warm = max(20, steps // 30)
sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min(1, (s + 1) / warm) * 0.5 * (1 + math.cos(math.pi * min(1, s / steps))))
print(f"train {len(train)} pairs, {n_batches} micro-batches/epoch, {steps} steps; val {len(val)}")
print(f"val loss before: {val_loss(val):.4f}", flush=True)
model.train(); step = micro = 0; t0 = time.time(); run = 0.0
done = False
while not done:
    for ids, att, lab in batches(train, True):
        loss = loss_of(ids, att, lab) / a.accum
        loss.backward(); run += loss.item(); micro += 1
        if micro % a.accum:
            continue
        torch.nn.utils.clip_grad_norm_(params, 1.0)
        opt.step(); sched.step(); opt.zero_grad(set_to_none=True); step += 1
        if step % 50 == 0:
            print(f"step {step}/{steps} loss {run / 50:.4f} lr {sched.get_last_lr()[0]:.2e} {(time.time() - t0) / 60:.1f} min", flush=True); run = 0.0
        if step % 500 == 0:
            print(f"  val loss {val_loss(val):.4f}", flush=True)
        if step >= steps:
            done = True; break
print(f"val loss after: {val_loss(val):.4f}   train time {(time.time() - t0) / 60:.1f} min", flush=True)
os.makedirs(a.out, exist_ok=True)
if not a.full:
    model = model.merge_and_unload()
model.config.use_cache = True
model.save_pretrained(a.out, safe_serialization=True); tok.save_pretrained(a.out)
json.dump(vars(a), open(os.path.join(a.out, "train_args.json"), "w"), indent=1)
del opt
torch.cuda.empty_cache()
import eval_hf  # noqa: E402
eval_hf.args = argparse.Namespace(test=os.path.join(HERE, "data", "e22_test.jsonl"))
model.eval()
rows = [json.loads(l) for l in open(eval_hf.args.test, encoding="utf-8")]
tok.padding_side = "left"
eval_hf.run(tok, model, rows, os.path.join(a.out, "e22"), os.path.basename(a.out.rstrip("/\\")))
