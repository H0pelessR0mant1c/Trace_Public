"""Rewrite a required ELF symbol version (Elf64 .gnu.version_r), e.g. VERS_1.28.2 -> VERS_1.32.0.
usage: verneed.py <in.so> <out.so> <old> <new>   (old/new must be the same length)"""
import struct, sys
def elf_hash(s):
    h = 0
    for c in s.encode():
        h = ((h << 4) + c) & 0xffffffff
        g = h & 0xf0000000
        if g: h ^= g >> 24
        h &= ~g & 0xffffffff
    return h
src, dst, old, new = sys.argv[1:5]
assert len(old) == len(new)
b = bytearray(open(src, 'rb').read())
assert b[:4] == b'\x7fELF' and b[4] == 2 and b[5] == 1, "ELF64 little-endian only"
shoff, = struct.unpack_from('<Q', b, 0x28); shentsize, shnum = struct.unpack_from('<HH', b, 0x3A)
secs = [struct.unpack_from('<IIQQQQIIQQ', b, shoff + i * shentsize) for i in range(shnum)]
count = 0
for s in secs:
    if s[1] != 0x6ffffffe: continue  # SHT_GNU_verneed
    strtab = secs[s[6]]; off = s[4]
    while True:
        vn_version, vn_cnt, vn_file, vn_aux, vn_next = struct.unpack_from('<HHIII', b, off)
        a = off + vn_aux
        for _ in range(vn_cnt):
            vna_hash, vna_flags, vna_other, vna_name, vna_next = struct.unpack_from('<IHHII', b, a)
            p = strtab[4] + vna_name
            name = b[p:b.index(0, p)].decode()
            if name == old:
                b[p:p + len(new)] = new.encode()
                struct.pack_into('<I', b, a, elf_hash(new))
                count += 1
            if vna_next == 0: break
            a += vna_next
        if vn_next == 0: break
        off += vn_next
open(dst, 'wb').write(b)
print(f"{src.split('/')[-1]}: patched {count}")
