"""Exercise bundled yt-dlp with host FFmpeg and a synthetic, CC0 test fixture."""

import http.server
import json
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import zipfile


def run(*args):
    subprocess.run(args, check=True)


def codecs(path):
    info = subprocess.check_output(
        [
            "ffprobe",
            "-v",
            "error",
            "-of",
            "json",
            "-show_entries",
            "stream=codec_name",
            path,
        ]
    )
    return sorted(stream["codec_name"] for stream in json.loads(info)["streams"])


with tempfile.TemporaryDirectory() as directory:
    root = Path(directory)
    with zipfile.ZipFile(sys.argv[1]) as archive:
        resource = "res/raw/ytdlp"
        if resource not in archive.namelist():
            # Optimized APKs shorten paths but retain the Android resource name.
            table = subprocess.check_output(
                ["aapt2", "dump", "resources", sys.argv[1]], text=True
            )
            match = re.search(r"raw/ytdlp\s+\(\) \(file\) (res/\S+)", table)
            if not match:
                raise RuntimeError("Missing bundled raw/ytdlp resource")
            resource = match.group(1)
        engine = archive.extract(resource, root)
    source = root / "fixture.mp4"
    run(
        "ffmpeg",
        "-v",
        "error",
        "-f",
        "lavfi",
        "-i",
        "testsrc2=size=320x180:rate=24",
        "-f",
        "lavfi",
        "-i",
        "sine=frequency=440",
        "-t",
        "2",
        "-c:v",
        "mpeg4",
        "-c:a",
        "aac",
        source,
    )
    data = source.read_bytes()
    (root / "video.mp4.part").write_bytes(data[:8192])
    resumed = threading.Event()

    class Fixture(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            start = 8192 if self.headers.get("Range") == "bytes=8192-" else 0
            self.send_response(206 if start else 200)
            if start:
                resumed.set()
                self.send_header(
                    "Content-Range", f"bytes {start}-{len(data) - 1}/{len(data)}"
                )
            self.send_header("Content-Type", "video/mp4")
            self.send_header("Content-Length", str(len(data) - start))
            self.end_headers()
            self.wfile.write(data[start:])

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        link = f"http://127.0.0.1:{server.server_port}/fixture.mp4"
        common = [
            sys.executable,
            engine,
            "--ignore-config",
            "--no-overwrites",
            "--part",
            "--sleep-requests",
            "1",
            "--sleep-interval",
            "5",
            "--max-sleep-interval",
            "15",
            "--retries",
            "10",
            "--fragment-retries",
            "10",
            "--retry-sleep",
            "http:exp=5:60",
            "--retry-sleep",
            "fragment:exp=2:30",
            "--no-abort-on-error",
            "--abort-on-unavailable-fragments",
            "--newline",
            "--no-colors",
            "--continue",
            "--yes-playlist",
            "--no-playlist",
            "--playlist-items",
            "1",
            "--embed-metadata",
            "--embed-thumbnail",
            "--convert-thumbnails",
            "jpg",
        ]
        run(
            *common,
            "-f",
            "bestaudio/best",
            "-x",
            "--audio-format",
            "mp3",
            "--audio-quality",
            "0",
            "-o",
            root / "music.%(ext)s",
            link,
        )
        run(
            *common,
            "-f",
            "bestvideo*+bestaudio/best",
            "--merge-output-format",
            "mp4",
            "--remux-video",
            "mp4",
            "-o",
            root / "video.%(ext)s",
            link,
        )
        server.shutdown()
    assert resumed.is_set(), "yt-dlp did not request the remaining bytes"
    assert codecs(root / "music.mp3") == ["mp3"]
    assert codecs(root / "video.mp4") == codecs(source)
    print("Media checks passed")
