"""Downloads dataset files from the Hugging Face Hub one at a time over plain HTTPS, resuming partial files, with
progress. (hf download stalled on this PC with several large files.)
usage: fetch.py <repo> <out-dir> <path-in-repo>..."""
import os
import sys
import time

import requests
from huggingface_hub import get_token, hf_hub_url

repo, out_dir, paths = sys.argv[1], sys.argv[2], sys.argv[3:]
headers = {"Authorization": f"Bearer {get_token()}"}
for p in paths:
    dst = os.path.join(out_dir, p.replace("/", os.sep))
    if os.path.exists(dst):
        print(f"have {dst}"); continue
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    part = dst + ".part"
    for attempt in range(20):
        have = os.path.getsize(part) if os.path.exists(part) else 0
        h = dict(headers, Range=f"bytes={have}-") if have else headers
        try:
            with requests.get(hf_hub_url(repo, p, repo_type="dataset"), headers=h, stream=True, timeout=60) as r:
                if r.status_code == 416:
                    break
                r.raise_for_status()
                total = have + int(r.headers.get("Content-Length", 0))
                t0, got = time.time(), 0
                with open(part, "ab" if have and r.status_code == 206 else "wb") as f:
                    for chunk in r.iter_content(1 << 22):
                        f.write(chunk); got += len(chunk)
                        print(f"\r{p}: {(have + got) / 2**30:.2f}/{total / 2**30:.2f} GB, "
                              f"{got / 2**20 / (time.time() - t0 + 1e-9):.1f} MB/s", end="", flush=True)
            break
        except (requests.RequestException, OSError) as e:
            print(f"\n{p}: {type(e).__name__}, retrying", flush=True); time.sleep(5)
    os.replace(part, dst)
    print(f"\ndone {dst}", flush=True)
