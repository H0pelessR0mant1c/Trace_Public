"""Merged HF model -> GGUF (f16) -> Q4_K_M with llama.cpp at the app's pinned build (b12465), then scores the Q4
GGUF through llama-server (greedy, the app's prompt string, CPU) with the same post-processing as eval_hf.
usage: export_gguf.py <hf-dir> <out.gguf> --llama-src <llama.cpp checkout> --llama-bin <dir with llama-quantize.exe>
       export_gguf.py --score-only <model.gguf> --llama-bin <dir>"""
import argparse
import json
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from llm_lib import prompt  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("hf", nargs="?")
ap.add_argument("out", nargs="?")
ap.add_argument("--llama-src")
ap.add_argument("--llama-bin", required=True)
ap.add_argument("--score-only")
ap.add_argument("--quant", default="Q4_K_M")
ap.add_argument("--test", default=os.path.join(HERE, "data", "e22_test.jsonl"))
ap.add_argument("--port", type=int, default=8931)
ap.add_argument("--tag", default="e22", help="name for the output files of this test set")
ap.add_argument("--comma-bias", default="", help="sweep a logit bias on ',' e.g. 0,0.5,1,1.5,2 (scores test halves)")
a = ap.parse_args()

gguf = a.score_only
if not gguf:
    f16 = a.out.replace(".gguf", "") + ".f16.gguf"
    subprocess.run([sys.executable, os.path.join(a.llama_src, "convert_hf_to_gguf.py"), a.hf, "--outfile", f16, "--outtype", "f16"], check=True)
    subprocess.run([os.path.join(a.llama_bin, "llama-quantize.exe"), f16, a.out, a.quant], check=True)
    gguf = a.out
    print(f"{gguf}: {os.path.getsize(gguf) / 2**20:.0f} MiB")

srv = subprocess.Popen([os.path.join(a.llama_bin, "llama-server.exe"), "-m", gguf, "--port", str(a.port), "-c", "4096", "-np", "4",
                        "-t", "6", "--no-webui", "-ngl", "0"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
try:
    for _ in range(120):
        try:
            if json.load(urllib.request.urlopen(f"http://127.0.0.1:{a.port}/health"))["status"] == "ok":
                break
        except Exception:
            time.sleep(1)

    def one(text, bias=0.0):
        req = {"prompt": prompt(text), "n_predict": 256, "temperature": 0, "top_k": 1, "cache_prompt": True,
               "stop": ["<|im_end|>"]}
        if bias:
            req["logit_bias"] = [[COMMA_ID, bias]]
        req = urllib.request.Request(f"http://127.0.0.1:{a.port}/completion", json.dumps(req).encode(),
                                     {"Content-Type": "application/json"})
        return json.load(urllib.request.urlopen(req))["content"].strip()

    def gen_with(bias):
        def gen(texts):
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(4) as ex:
                return list(ex.map(lambda t: one(t, bias), texts))
        return gen

    def tokenize(s):
        req = urllib.request.Request(f"http://127.0.0.1:{a.port}/tokenize", json.dumps({"content": s}).encode(),
                                     {"Content-Type": "application/json"})
        return json.load(urllib.request.urlopen(req))["tokens"]

    COMMA_ID = tokenize(",")[0]
    import eval_hf
    rows = [json.loads(l) for l in open(a.test, encoding="utf-8")]
    stem = gguf.replace(".gguf", "")
    if not a.comma_bias:
        eval_hf.run(None, None, rows, f"{stem}.{a.tag}", os.path.basename(gguf), gen=gen_with(0.0), test=a.test)
    else:
        # A logit bias on the "," token (llama.cpp's logit-bias sampler, which the app could set too). Scored on two
        # halves of the test set, so a value picked on one half can be checked on the other.
        halves = {"A": rows[0::2], "B": rows[1::2]}
        for h, part in halves.items():
            p = f"{stem}.{a.tag}{h}.test.jsonl"
            with open(p, "w", encoding="utf-8") as f:
                f.writelines(json.dumps(r, ensure_ascii=False) + "\n" for r in part)
            halves[h] = (part, p)
        for b in [float(x) for x in a.comma_bias.split(",")]:
            for h, (part, p) in halves.items():
                eval_hf.run(None, None, part, f"{stem}.{a.tag}{h}.bias{b:g}", f"{os.path.basename(gguf)} bias {b:g} half {h}",
                            gen=gen_with(b), test=p)
finally:
    srv.terminate()
