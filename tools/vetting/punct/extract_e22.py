"""Real spontaneous speech with punctuated transcripts (Earnings-22, distil-whisper/earnings22 'chunked').
Fillers are removed from the reference (Trace removes them too). usage: extract_e22.py <parquet> <out-dir> <n>"""
import sys, io, os, re, random, json, pyarrow.parquet as pq, soundfile as sf
src, out, n = sys.argv[1], sys.argv[2], int(sys.argv[3])
t = pq.read_table(src).to_pylist(); random.Random(11).shuffle(t)
FILL = r"(?:um+|uh+|erm|er|ah|mm+|hmm+)"
def clean_ref(s):
    s = re.sub(rf"(?i),?\s*\b{FILL}\b,?", lambda m: "," if m.group(0).startswith(",") and m.group(0).endswith(",") else "", s)
    s = re.sub(r"\s+,", ",", s); s = re.sub(r",\s*,", ",", s); s = re.sub(r"\s{2,}", " ", s).strip()
    s = re.sub(r"^,\s*", "", s)
    return s[:1].upper() + s[1:]
k = 0; refs = open(os.path.join(out, "refs.jsonl"), "w")
for r in t:
    txt = r["transcription"]
    if re.search(r"(?i)inaudible|crosstalk|\[|…|\w-\s|--", txt): continue
    a, sr = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32")
    if not (5 <= len(a) / sr <= 30) or len(txt.split()) < 12: continue
    name = f"e22-{k:03d}.wav"; sf.write(os.path.join(out, name), a, sr, subtype="PCM_16")
    refs.write(json.dumps({"name": name, "cat": "real", "ref": clean_ref(txt)}) + "\n"); k += 1
    if k >= n: break
print(k)
