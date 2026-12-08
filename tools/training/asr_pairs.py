"""Real ASR pairs: runs the app's Parakeet (v2 int8, sherpa-onnx) over a speech dataset in parquet and writes
{id, src, ref, parakeet, input} per clip, where input = Trace's rules over Parakeet's text (rules.py).
Each clip is one Parakeet pass (clips over 28 s are skipped), with 0.3 s of silence before it like the app.
usage: asr_pairs.py <parakeet-dir> <out.jsonl> <src-label> <text-col> <parquet>... [--limit N] [--threads N]
"""
import argparse
import io
import json
import os
import sys
import time

import numpy as np
import pyarrow.parquet as pq
import sherpa_onnx
import soundfile as sf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rules import cleanup  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("model")
ap.add_argument("out")
ap.add_argument("src")
ap.add_argument("text_col")
ap.add_argument("parquet", nargs="+")
ap.add_argument("--limit", type=int, default=0)
ap.add_argument("--threads", type=int, default=10)
ap.add_argument("--batch", type=int, default=24)
ap.add_argument("--id-col", default="audio_id")
ap.add_argument("--ref-format", default="plain", choices=["plain", "giga"],
                help="giga: GigaSpeech's upper-case text with <COMMA>/<PERIOD>/... tags")
ap.add_argument("--skip", default="", help="col=value: skip rows where col equals value (GigaSpeech audiobooks: source=0)")
a = ap.parse_args()
SKIP = a.skip.split("=", 1) if a.skip else None
GIGA_TAGS = {"<COMMA>": ",", "<PERIOD>": ".", "<QUESTIONMARK>": "?", "<EXCLAMATIONPOINT>": "!"}


def giga_ref(t):
    """'AS THEY'RE LEAVING <COMMA> CAN KASH ...' -> "as they're leaving, can kash ..." (case is taken from the ASR).
    None for garbage utterances (<SIL>, <MUSIC>, <NOISE>, <OTHER>)."""
    out = []
    for w in t.split():
        if w in GIGA_TAGS:
            if out:
                out[-1] += GIGA_TAGS[w]
        elif w.startswith("<"):
            return None
        else:
            out.append(w.lower())
    return " ".join(out)

rec = sherpa_onnx.OfflineRecognizer.from_transducer(
    encoder=f"{a.model}/encoder.int8.onnx", decoder=f"{a.model}/decoder.int8.onnx", joiner=f"{a.model}/joiner.int8.onnx",
    tokens=f"{a.model}/tokens.txt", num_threads=a.threads, model_type="nemo_transducer")
LEAD, TRAIL = np.zeros(4800, np.float32), np.zeros(9600, np.float32)

done = set()
if os.path.exists(a.out):
    done = {json.loads(l)["id"] for l in open(a.out, encoding="utf-8")}
out = open(a.out, "a", encoding="utf-8")


def load(b):
    x, sr = sf.read(io.BytesIO(b), dtype="float32")
    if x.ndim > 1:
        x = x.mean(axis=1).astype(np.float32)
    if sr != 16000:
        x = np.interp(np.arange(0, len(x), sr / 16000), np.arange(len(x)), x).astype(np.float32)
    return x


def flush(batch):
    # Pad every clip to a whole second (more trailing silence) so ONNX Runtime sees few shapes: with many different
    # batch shapes its memory arena kept growing (20 GB after 1,000 clips).
    streams = []
    width = max(len(x) for _, _, x in batch) + len(LEAD) + len(TRAIL)
    width = -(-width // 16000) * 16000
    for _, _, x in batch:
        s = rec.create_stream()
        s.accept_waveform(16000, np.concatenate([LEAD, x, np.zeros(width - len(LEAD) - len(x), np.float32)]))
        streams.append(s)
    rec.decode_streams(streams)
    for (cid, ref, x), s in zip(batch, streams):
        pk = s.result.text.strip()
        out.write(json.dumps({"id": cid, "src": a.src, "dur": round(len(x) / 16000, 2), "ref": ref, "parakeet": pk,
                              "input": cleanup(pk) if pk else ""}, ensure_ascii=False) + "\n")
    out.flush()


n, secs, t0 = 0, 0.0, time.time()
for path in a.parquet:
    f = pq.ParquetFile(path)
    for g in range(f.metadata.num_row_groups):
        clips = []
        cols = [a.id_col, a.text_col, "audio"] + ([SKIP[0]] if SKIP else [])
        for r in f.read_row_group(g, columns=cols).to_pylist():
            if SKIP and str(r[SKIP[0]]) == SKIP[1]:
                continue
            cid, ref = str(r[a.id_col]), (r[a.text_col] or "").strip()
            if a.ref_format == "giga" and ref:
                ref = giga_ref(ref)
            if cid in done or not ref:
                continue
            x = load(r["audio"]["bytes"])
            if 1.5 <= len(x) / 16000 <= 28:
                clips.append((cid, ref, x))
        if a.limit:
            clips = clips[:a.limit - n]
        clips.sort(key=lambda c: len(c[2]))  # similar lengths per batch: little padding
        for i in range(0, len(clips), a.batch):
            batch = clips[i:i + a.batch]
            flush(batch)
            n += len(batch); secs += sum(len(c[2]) for c in batch) / 16000
            print(f"\r{n} clips, {secs / 3600:.2f} h audio, {secs / (time.time() - t0):.0f}x realtime", end="", flush=True)
        del clips
        if a.limit and n >= a.limit:
            break
    if a.limit and n >= a.limit:
        break
print(f"\ndone: {n} clips, {secs / 3600:.2f} h in {(time.time() - t0) / 60:.1f} min")
