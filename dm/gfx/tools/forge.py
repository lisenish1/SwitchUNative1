# SWITCHU(upstream-candidate): Ubisoft's AnvilNext archives (.forge, "scimitar"), as the Switch's Assassin's Creed IV: Black Flag and Rogue (The Rebel
# Collection) store them, read for their shaders.
#
#   - The file starts "scimitar\0" (version 27). Its data files are compressed blocks, each:
#       u64 0x1004FA9957FBAA33, u16 version (1), u8 compression (0), u16 max chunk size (0x8000), u16 max compressed chunk size, u16 chunk count,
#       chunk count x {u16 size, u16 compressed size}, then each chunk: u32 checksum and its bytes (stored when the two sizes are equal, else LZO1X).
#     Rogue's archives (its add-on content) are version 2: the same but for a u32 max chunk size (0x40000, top bit set) and u32 chunk sizes.
#     A data file is a small header block and one or more data blocks; a data block's chunks decode to one buffer.
#   - The shaders are NVN shader files (BNSH) inside the data blocks, ordinary but for the signature's last four bytes, which the game's tools fill (a BNSH
#     signature is 'BNSH' and four zeros). Their headers survive LZO as literal bytes, so only the blocks whose compressed bytes hold 'BNSH' are decoded.
import struct, sys, os

# An NSP-direct RomFS path is virtual: use romfs.py's bounded open/mmap wrappers,
# rather than the host filesystem's open() and mmap(). Ordinary files still pass
# through unchanged, so this also works when shader_split.py reads an extracted dump.
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../tools'))
from romfs import open, mmap
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import hvp   # its LZO1X decoder (lzo1x_decompress_safe's checks)

MAGIC = b'scimitar\0'
BLOCK = struct.pack('<Q', 0x1004FA9957FBAA33)

class Error(Exception): pass

def blocks(m):
    """The offsets of the compressed blocks in the mapped file"""
    out = []; i = m.find(BLOCK)
    while i != -1: out.append(i); i = m.find(BLOCK, i + 1)
    return out

def decode(m, h, where):
    """The decoded bytes of the compressed block at h"""
    ver = struct.unpack_from('<H', m, h + 8)[0]
    if ver == 1: n = struct.unpack_from('<H', m, h + 15)[0]; size, fmt = 4, '<HH'
    elif ver == 2: n = struct.unpack_from('<H', m, h + 15)[0]; size, fmt = 8, '<II'
    else: raise Error(f'{where}: block @{h:#x} version {ver}, not 1 or 2')
    p = h + 17 + size * n
    out = bytearray()
    for k in range(n):
        u, c = struct.unpack_from(fmt, m, h + 17 + size * k)
        if p + 4 + c > len(m): raise Error(f'{where}: block @{h:#x} chunk {k} runs past the end of the file')
        src = m[p + 4:p + 4 + c]
        out += src if u == c else hvp.lzo1x(src, u, f'{where} block @{h:#x} chunk {k}')
        p += 4 + c
    return out

def normalize(d):
    """Each BNSH file's signature as nn::gfx writes it ('BNSH' and four zeros), so the BNSH reader finds it; → how many"""
    n = 0; i = d.find(b'BNSH')
    while i != -1:
        if i + 0x64 <= len(d) and d[i + 0xC:i + 0xE] == b'\xff\xfe' and d[i + 0x60:i + 0x64] == b'grsc':
            d[i + 4:i + 8] = b'\0\0\0\0'; n += 1
        i = d.find(b'BNSH', i + 4)
    return n

def shader_blocks(path, where):
    """(block offset, decoded bytes with normalized BNSH signatures) for each block that holds a BNSH file; Error when the file is not a forge"""
    with open(path, 'rb') as f:
        m = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)
        try:
            if m[:9] != MAGIC: raise Error(f'{where}: not a forge')
            bs = blocks(m)
            for k, h in enumerate(bs):
                end = bs[k + 1] if k + 1 < len(bs) else len(m)
                if m.find(b'BNSH', h, end) == -1: continue
                d = decode(m, h, where)
                if normalize(d): yield h, d
        finally:
            m.close()

if __name__ == '__main__':   # forge.py <file.forge>: what it holds
    tot = files = 0
    for h, d in shader_blocks(sys.argv[1], sys.argv[1]):
        n = d.count(b'BNSH\0\0\0\0'); tot += n; files += 1
        print(f'block @{h:#x}: {len(d) / 1e6:.1f} MB, {n} BNSH files')
    print(f'{files} blocks, {tot} BNSH files')
