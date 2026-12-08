"""Clean punctuated text for synthetic pairs, one passage per line in <out-dir>/<src>.txt.
  soda:      SODA dialogues (allenai/soda, CC BY 4.0): each turn is a passage.
  voxpopuli: VoxPopuli English raw transcripts (facebook/voxpopuli, CC0), shards 10-29 only (0-9 are kept for ASR pairs);
             only the text column is read, over HTTP.
usage: get_text.py <out-dir> [soda|voxpopuli]..."""
import os
import sys

import pyarrow.parquet as pq
from huggingface_hub import HfFileSystem, hf_hub_download

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
which = sys.argv[2:] or ["soda", "voxpopuli"]

if "soda" in which:
    p = hf_hub_download("allenai/soda", "train.parquet", repo_type="dataset", local_dir=os.path.join(out, "_soda"))
    n = 0
    with open(os.path.join(out, "soda.txt"), "w", encoding="utf-8") as f:
        for batch in pq.ParquetFile(p).iter_batches(columns=["dialogue"], batch_size=20000):
            for d in batch.column("dialogue").to_pylist():
                for turn in d:
                    t = " ".join(turn.split())
                    if t:
                        f.write(t + "\n"); n += 1
    print("soda turns", n)

if "mediasum" in which:
    # MediaSum (Zhu et al. 2021, NPR/CNN interview transcripts; research use only): each utterance is a passage.
    import json
    import zipfile
    z = hf_hub_download("ccdv/mediasum", "train_data.zip", repo_type="dataset", local_dir=os.path.join(out, "_mediasum"))
    n = 0
    with zipfile.ZipFile(z) as zf, open(os.path.join(out, "mediasum.txt"), "w", encoding="utf-8") as f:
        name = next(x for x in zf.namelist() if x.endswith(".txt"))
        with zf.open(name) as src:
            for line in src:
                for u in json.loads(line).get("utt", []):
                    t = " ".join(u.split())
                    if t:
                        f.write(t + "\n"); n += 1
    print("mediasum utterances", n)

if "voxpopuli" in which:
    fs = HfFileSystem(); n = 0
    with open(os.path.join(out, "voxpopuli.txt"), "w", encoding="utf-8") as f:
        for k in range(10, 30):
            pf = pq.ParquetFile(fs.open(f"datasets/facebook/voxpopuli/en/train-{k:05d}-of-00030.parquet"))
            for g in range(pf.metadata.num_row_groups):
                for t in pf.read_row_group(g, columns=["raw_text"]).column("raw_text").to_pylist():
                    t = " ".join((t or "").split())
                    if t:
                        f.write(t + "\n"); n += 1
            print("voxpopuli shard", k, n, flush=True)
    print("voxpopuli passages", n)
