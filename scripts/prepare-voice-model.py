"""Repack the Vosk ZIP from voice-time/NOTICE.txt using Python 3.14+ and libzstd 1.6.0."""

import hashlib
import json
import sys
import zipfile
from compression import zstd
from pathlib import Path

MODEL = "vosk-model-small-en-us-0.15"
SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/voice-time"
CHUNK_SIZE = 6 * 1024 * 1024
STRIDES = {"am/final.mdl": 4, "ivector/final.dubm": 4, "ivector/final.mat": 4, "ivector/final.ie": 8}


def shuffle(data, stride):
    # Group corresponding bytes of neighboring weights. Leave any partial word intact.
    end = len(data) // stride * stride
    return b"".join(data[i:end:stride] for i in range(stride)) + data[end:]


def pack(source):
    if hashlib.sha256(source.read_bytes()).hexdigest() != SHA256:
        raise ValueError(f"Expected the original {MODEL}.zip")
    index = []
    frames = bytearray()
    options = {
        zstd.CompressionParameter.compression_level: 16,
        zstd.CompressionParameter.checksum_flag: 1,
    }
    with zipfile.ZipFile(source) as archive:
        for entry in archive.infolist():
            if entry.is_dir():
                continue
            name = Path(entry.filename).relative_to(MODEL).as_posix()
            stride = STRIDES.get(name, 1)
            sizes = []
            with archive.open(entry) as stream:
                while chunk := stream.read(CHUNK_SIZE):
                    frame = zstd.compress(shuffle(chunk, stride), options=options)
                    sizes.append(len(frame))
                    frames.extend(frame)
            index.append(dict(path=name, stride=stride, frames=sizes))
    (OUTPUT / "model.zst").write_bytes(frames)
    (OUTPUT / "model.json").write_text(json.dumps(index, indent=2) + "\n")


if __name__ == "__main__":
    pack(Path(sys.argv[1]))
