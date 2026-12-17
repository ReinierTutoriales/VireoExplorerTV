"""Build valid large fixtures from CI's tiny PNG and fast-start H.264 MP4."""

import struct
import sys
import zlib
from pathlib import Path

MIB = 1024**2
GIB = 1024**3


def image_fixture(source, target):
    original = source.read_bytes()
    assert original[-8:-4] == b"IEND"
    # A valid private ancillary PNG chunk which a viewer need not decode.
    tag = b"vpAg"
    zeros = b"\0" * MIB
    crc = zlib.crc32(tag)
    with target.open("wb") as output:
        output.write(original[:-12])
        output.write(struct.pack(">I4s", 33 * MIB, tag))
        for _ in range(33):
            output.write(zeros)
            crc = zlib.crc32(zeros, crc)
        output.write(struct.pack(">I", crc))
        output.write(original[-12:])


def atoms(data):
    start = 0
    while start < len(data):
        size, tag = struct.unpack_from(">I4s", data, start)
        assert 8 <= size <= len(data) - start, (size, tag)
        yield tag, data[start + 8:start + size]
        start += size


def atom(tag, payload):
    return struct.pack(">I4s", len(payload) + 8, tag) + payload


def rewrite_offsets(payload, delta):
    result = []
    for tag, value in atoms(payload):
        if tag in (b"trak", b"mdia", b"minf", b"stbl"):
            value = rewrite_offsets(value, delta)
        elif tag == b"stco":
            count = struct.unpack_from(">I", value, 4)[0]
            offsets = struct.unpack_from(f">{count}I", value, 8)
            value = value[:8] + struct.pack(f">{count}Q", *(offset + delta for offset in offsets))
            tag = b"co64"
        result.append(atom(tag, value))
    return b"".join(result)


def video_fixture(source, target):
    parts = list(atoms(source.read_bytes()))
    tags = [tag for tag, _ in parts]
    assert tags.index(b"moov") < tags.index(b"mdat")
    moov = next(payload for tag, payload in parts if tag == b"moov")
    padding = 5 * GIB
    delta = padding + len(rewrite_offsets(moov, 0)) - len(moov)
    with target.open("wb") as output:
        for tag, value in parts:
            if tag == b"moov":
                value = rewrite_offsets(value, delta)
            if tag == b"mdat":
                # A sparse ISO BMFF free box puts real sample bytes beyond 5 GiB.
                output.write(struct.pack(">I4sQ", 1, b"free", padding))
                output.seek(padding - 16, 1)
            output.write(atom(tag, value))


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    image_fixture(folder / "vireo-image.png", folder / "vireo-large-image.png")
    video_fixture(folder / "vireo-video.mp4", folder / "vireo-large-video.mp4")
