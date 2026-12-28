"""Exercise bundled yt-dlp with host FFmpeg and a synthetic, CC0 test fixture."""

import http.server
from io import BytesIO
import time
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
        abis = {
            name.split("/")[1]
            for name in archive.namelist()
            if name.startswith("lib/") and name.endswith(".so")
        }
        assert len(abis) == 1, abis
        abi = abis.pop()
        assert abi in ("arm64-v8a", "armeabi-v7a"), abi
        assert f"-{abi}-" in f"{Path(sys.argv[1]).stem}-", (
            "APK filename and native libraries disagree"
        )
        root_lib = f"lib/{abi}/"
        for binary in ("libqjs.so", "libpython.so", "libffmpeg.so", "libffprobe.so"):
            assert archive.read(root_lib + binary).startswith(b"\x7fELF")
        assert zipfile.is_zipfile(BytesIO(archive.read(root_lib + "libffmpeg.zip.so")))
        with zipfile.ZipFile(
            BytesIO(archive.read(root_lib + "libpython.zip.so"))
        ) as runtime:
            assert runtime.testzip() is None
            names = set(runtime.namelist())
            assert "usr/lib/quickjs/libquickjs.a" not in names
            assert not any("/lib-dynload/_test" in name for name in names)
            assert "usr/etc/tls/cert.pem" in names
            for module in ("mutagen", "Cryptodome"):
                assert f"usr/lib/python3.12/site-packages/{module}/__init__.py" in names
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
        plugin = archive.read("assets/aster_pipeline.py")
        worker = archive.extract("assets/aster_worker.py", root)
    plugins = root / "plugins"
    module = plugins / "aster/yt_dlp_plugins/postprocessor/aster_pipeline.py"
    module.parent.mkdir(parents=True)
    module.write_bytes(plugin)
    pipeline = [
        "--plugin-dirs",
        plugins,
        "--use-postprocessor",
        "AsterPipeline:when=before_dl",
    ]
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
    original = root / "fixture.m4a"
    run("ffmpeg", "-v", "error", "-i", source, "-vn", "-c:a", "copy", original)
    cover = subprocess.check_output(
        [
            "ffmpeg",
            "-v",
            "error",
            "-i",
            source,
            "-frames:v",
            "1",
            "-threads",
            "1",
            "-f",
            "mjpeg",
            "-",
        ]
    )
    data = source.read_bytes()
    (root / "video.mp4.part").write_bytes(data[:8192])
    resumed = threading.Event()

    rejected = []
    started = set()
    transferring = set()
    events = threading.Condition()
    release = threading.Event()

    class Fixture(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == "/cover.jpg":
                self.send_response(200)
                self.send_header("Content-Type", "image/jpeg")
                self.send_header("Content-Length", str(len(cover)))
                self.end_headers()
                self.wfile.write(cover)
                return
            if self.path == "/fixture.m4a":
                self.send_response(200)
                self.send_header("Content-Type", "audio/mp4")
                self.send_header("Content-Length", str(original.stat().st_size))
                self.end_headers()
                self.wfile.write(original.read_bytes())
                return
            if self.path.startswith("/parallel"):
                with events:
                    if self.path in started:
                        transferring.add(self.path)
                    started.add(self.path)
                    events.notify_all()
                if self.path in transferring:
                    release.wait(30)
            if self.path == "/limited.mp4":
                rejected.append(time.monotonic())
                if len(rejected) == 1:
                    self.send_response(429)
                    self.send_header("Retry-After", "16")
                    self.end_headers()
                    return
            if self.path == "/playlist":
                html = b"""<html><head><title>Test playlist</title></head><body>
                <iframe src="https://www.youtube.com/embed/Abc_123-456"></iframe>
                <iframe src="https://www.youtube.com/embed/Def_123-456"></iframe>
                </body></html>"""
                self.send_response(200)
                self.send_header("Content-Type", "text/html")
                self.send_header("Content-Length", str(len(html)))
                self.end_headers()
                self.wfile.write(html)
                return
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
        inspect = [
            sys.executable,
            engine,
            "--ignore-config",
            *pipeline,
            "--flat-playlist",
            "--yes-playlist",
        ]
        summary = [*inspect, "--playlist-items", "1:0", "--dump-single-json"]
        assert (
            json.loads(subprocess.check_output([*summary, link]))["title"] == "fixture"
        )
        playlist = link.replace("fixture.mp4", "playlist")
        header = json.loads(subprocess.check_output([*summary, playlist]))
        assert header["entries"] == []
        assert header["title"] == "Test playlist"
        for start in (1, 2):
            rows = subprocess.check_output(
                [
                    *inspect,
                    "--lazy-playlist",
                    "--playlist-start",
                    str(start),
                    "--print",
                    "%(.{id,title,url,webpage_url,ie_key,extractor_key,thumbnail,thumbnails,duration,playlist_index})j",
                    playlist,
                ]
            )
            assert [
                json.loads(line)["playlist_index"] for line in rows.splitlines()
            ] == list(range(start, 3))
        common = [
            sys.executable,
            engine,
            "--ignore-config",
            "--no-overwrites",
            "--part",
            *pipeline,
            "--concurrent-fragments",
            "4",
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
        ]
        # Use only synthetic data to check independent tags, chapters and exports.
        info = root / "input.json"
        info.write_text(
            json.dumps(
                dict(
                    thumbnail=link.replace("fixture.mp4", "cover.jpg"),
                    id="local",
                    title="Local fixture",
                    uploader="Test artist",
                    album="Test album",
                    description="Test description",
                    url=link,
                    webpage_url=link,
                    ext="mp4",
                    extractor="generic",
                    extractor_key="Generic",
                    duration=2,
                    chapters=[dict(start_time=0, end_time=2, title="First chapter")],
                    subtitles={
                        "en": [
                            dict(
                                ext="vtt",
                                data="WEBVTT\n\n00:00.000 --> 00:01.000\nTest\n",
                            )
                        ]
                    },
                )
            )
        )
        for name, fields in [("title", "title,json"), ("album", "album,description")]:
            flags = (
                [
                    "--no-embed-chapters",
                    "--write-subs",
                    "--sub-format",
                    "vtt/best",
                    "--convert-subs",
                    "vtt",
                ]
                if name == "title"
                else [
                    "--embed-chapters",
                    "--write-thumbnail",
                    "--embed-thumbnail",
                    "--convert-thumbnails",
                    "jpg",
                ]
            )
            run(
                *common,
                "--embed-metadata",
                "--no-embed-info-json",
                "--extractor-args",
                f"aster:fields={fields}",
                *flags,
                "--load-info-json",
                info,
                "-o",
                root / f"{name}.%(ext)s",
            )
            probe = json.loads(
                subprocess.check_output(
                    [
                        "ffprobe",
                        "-v",
                        "error",
                        "-of",
                        "json",
                        "-show_chapters",
                        "-show_format",
                        root / f"{name}.mp4",
                    ]
                )
            )
            tags = probe["format"]["tags"]
            if name == "title":
                assert (
                    tags["title"] == "Local fixture" and tags["artist"] == "Test artist"
                ), tags
                assert (
                    "description" not in tags
                    and "album" not in tags
                    and not probe["chapters"]
                ), probe
                assert (root / "title.en.vtt").read_text().startswith("WEBVTT")
                exported = json.loads((root / "title.info.json").read_text())
                assert (
                    exported["album"] == "Test album"
                    and "url" not in exported
                    and "formats" not in exported
                )
            else:
                assert (
                    tags["album"] == "Test album"
                    and tags["description"] == "Test description"
                ), tags
                assert (
                    "title" not in tags
                    and "artist" not in tags
                    and len(probe["chapters"]) == 1
                ), probe
                assert not (root / "album.info.json").exists()
                assert (root / "album.jpg").read_bytes() == cover
                assert "mjpeg" in codecs(root / "album.mp4")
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
        # The same interpreter must release both gates and select formats afresh.
        # Pipe all jobs at once so a missing destination handshake fails on timeout.
        requests = [
            json.dumps(dict(token="preview", prefetch=True, url=link, args=[])),
            json.dumps(dict(token="repeat", prefetch=True, url=link, args=[])),
        ]
        pending = root / ".pending-123-fixture.mp4"
        pending.touch()
        for index, target in enumerate(("mp4", "mp4", "mp3")):
            args = [
                "--no-overwrites",
                "--continue",
                "--part",
                "--newline",
                "--no-colors",
                "--no-playlist",
                "--playlist-items",
                "1",
                "-o",
                str(root / f"worker{index}.%(ext)s"),
            ]
            if target == "mp4":
                args.extend(
                    [
                        "-f",
                        "bestvideo*+bestaudio/best",
                        "--merge-output-format",
                        "mp4",
                        "--remux-video",
                        "mp4",
                    ]
                )
            else:
                args.extend(
                    [
                        "-f",
                        "bestaudio/best",
                        "-x",
                        "--audio-format",
                        "mp3",
                        "--audio-quality",
                        "0",
                    ]
                )
            requests.append(
                json.dumps(
                    dict(
                        token=f"job{index}",
                        target=target,
                        automatic=True,
                        url=link,
                        args=args,
                    )
                )
            )
            if target == "mp4":
                requests.append(json.dumps(str(pending) if index == 0 else ""))
        requests.append(
            json.dumps(
                dict(
                    token="native",
                    target="original",
                    automatic=True,
                    url=link.replace(".mp4", ".m4a"),
                    args=[
                        "--no-playlist",
                        "-f",
                        "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio[ext=mp3]/bestaudio[ext=opus]",
                        "-o",
                        str(root / "native.%(ext)s"),
                    ],
                )
            )
        )
        requests.append(json.dumps(""))
        log = subprocess.check_output(
            [sys.executable, "-u", worker, engine, plugins],
            input="\n".join(requests) + "\n",
            text=True,
            timeout=60,
            stderr=subprocess.STDOUT,
        )
        assert (
            log.count("ASTER_READY") == 1 and log.count("Aster: cached formats") == 3
        ), log
        before, jobs = log.split("repeat prepared", 1)
        assert "preview prepared" in before and "Aster: transferring" not in before, log
        assert "Aster: cached formats" in jobs.split("job0 direct", 1)[0], log
        assert "job0 direct" in log and "job1 saved" in log and "job2 saved" in log, log
        assert (
            pending.read_bytes() == data and (root / "worker1.mp4").read_bytes() == data
        )
        assert codecs(root / "worker2.mp3") == ["mp3"]
        assert "native saved" in log, log
        assert (root / "native.m4a").read_bytes() == original.read_bytes()
        for slots in (2, 1):
            started.clear()
            transferring.clear()
            release.clear()
            options = common.copy()
            if slots == 1:
                options[options.index("--concurrent-fragments") + 1] = "1"
                options.extend(["--limit-rate", "512K"])
            jobs = [
                subprocess.Popen(
                    [
                        *options,
                        "-o",
                        root / f"parallel{slots}-{i}.%(ext)s",
                        link.replace("fixture", f"parallel{slots}-{i}"),
                    ],
                    stdout=subprocess.PIPE,
                    text=True,
                )
                for i in range(3)
            ]
            try:
                with events:
                    assert events.wait_for(
                        lambda: len(started) == 3 and len(transferring) >= slots, 30
                    )
                    assert not events.wait_for(lambda: len(transferring) > slots, 0.5)
            finally:
                release.set()
                for job in jobs:
                    output, _ = job.communicate(timeout=45)
                    assert job.returncode == 0 and "Aster: processing" in output, output
            assert len(transferring) == 3
        result = subprocess.check_output(
            [
                *common,
                "-o",
                root / "limited.%(ext)s",
                link.replace("fixture", "limited"),
            ],
            text=True,
            timeout=65,
        )
        assert "Aster: rate limited" in result
        assert rejected[1] - rejected[0] >= 16
        server.shutdown()
    assert resumed.is_set(), "yt-dlp did not request the remaining bytes"
    assert codecs(root / "music.mp3") == ["mp3"]
    assert codecs(root / "video.mp4") == codecs(source)
    print("Media checks passed")
