"""Downloads the Parakeet TDT 0.6B v2 int8 build the app uses (same commit as ModelCatalog.kt).
usage: get_parakeet.py <out-dir>"""
import os
import sys
import urllib.request

BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/"
FILES = {"encoder.int8.onnx": 652282309, "decoder.int8.onnx": 7257753, "joiner.int8.onnx": 1739080, "tokens.txt": 9384}
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
for name, size in FILES.items():
    p = os.path.join(out, name)
    if os.path.exists(p) and os.path.getsize(p) == size:
        continue
    urllib.request.urlretrieve(BASE + name, p)
    assert os.path.getsize(p) == size, (name, os.path.getsize(p))
    print("got", name)
print("ok")
