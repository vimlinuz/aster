"""One private, sequential yt-dlp interpreter per active Aster worker."""

import json
import os
import sys
import time
from pathlib import Path

sys.path.insert(0, sys.argv[1])
sys.path.insert(0, str(Path(sys.argv[2]) / "aster/yt_dlp_plugins/postprocessor"))
from yt_dlp import YoutubeDL, parse_options
from yt_dlp.globals import plugin_dirs
from yt_dlp.postprocessor.ffmpeg import FFmpegExtractAudioPP, FFmpegVideoRemuxerPP
from aster_pipeline import AsterPipelinePP

plugin_dirs.value = []
cache = {}


class Session(YoutubeDL):
    def remember_formats(self, info):
        if (
            not info
            or info.get("_type", "video") != "video"
            or info.get("is_live")
            or info.get("live_status") in ("is_live", "is_upcoming", "post_live")
            or not isinstance(info.get("formats"), (list, tuple))
        ):
            return
        # Caption URLs and storyboards can dwarf the actual media formats.
        # Subtitle jobs bypass this cache. Don't materialize lazy playlist entries.
        media = {
            k: v
            for k, v in info.items()
            if k
            not in (
                "subtitles",
                "automatic_captions",
                "comments",
                "__post_extractor",
            )
        }
        media["formats"] = [f for f in info["formats"] if f.get("protocol") != "mhtml"]
        if not media["formats"]:
            return
        try:
            data = json.dumps(media, allow_nan=False)
        except (TypeError, ValueError):
            return
        if len(data) <= 512_000:
            if len(cache) >= 4:
                cache.pop(next(iter(cache)))
            cache[self.link] = (time.monotonic() + 120, data)

    def process_ie_result(self, ie_result, download=True, extra_info=None):
        if ie_result.get("webpage_url") == self.link:
            self.remember_formats(ie_result)
        return super().process_ie_result(ie_result, download, extra_info)

    def process_info(self, info):
        ext = info.get("ext")
        codec = info.get("acodec", "")
        matched = (
            not info.get("requested_formats")
            and (ext == self.target or self.target == "original")
            and (
                self.target in ("mp4", "mkv", "original")
                or (
                    self.automatic
                    and info.get("vcodec") == "none"
                    and (
                        (ext == "m4a" and codec in ("aac", "mp4a.40.2"))
                        or (ext in ("mp3", "opus") and codec == ext)
                    )
                )
            )
        )
        if matched:
            self._pps["post_process"] = [
                pp
                for pp in self._pps["post_process"]
                if not isinstance(pp, (FFmpegExtractAudioPP, FFmpegVideoRemuxerPP))
            ]
        self.direct = (
            matched
            and info.get("protocol") in ("http", "https")
            and not info.get("is_live")
            and not info.get("fragments")
            and not info.get("stretched_ratio")
            and info.get("container") != "m4a_dash"
            and not self._pps["post_process"]
        )
        if self.direct:
            print(f"{self.token} destination {ext}", flush=True)
            self.pending = json.loads(sys.stdin.readline())
            self.direct = bool(self.pending)
        return super().process_info(info)

    def dl(self, name, info, subtitle=False, test=False):
        if self.direct and not subtitle and not test:
            # Only the app-created, empty, pending MediaStore file may be overwritten.
            self.params.update(nopart=True, overwrites=True)
            return super().dl(self.pending, info)
        return super().dl(name, info, subtitle, test)

    def post_process(self, filename, info, files_to_move=None):
        if self.direct:
            filename = self.pending
            info["__finaldir"] = os.path.dirname(filename)
        return super().post_process(filename, info, files_to_move)


class StaleFormats(Exception):
    pass


def prefetch(job):
    link = job["url"]
    if cache.get(link, (0, None))[0] > time.monotonic():
        return "prepared"
    options = parse_options(
        [
            "--ignore-config",
            "--no-cache-dir",
            "--no-playlist",
            "--socket-timeout",
            "8",
            "--extractor-retries",
            "0",
            *job["args"],
        ]
    ).ydl_opts
    with Session(options) as ydl:
        ydl.link = link
        # Share the normal HTTP cooldown, but never acquire a transfer slot,
        # follow a playlist, select a format, or start a media download.
        AsterPipelinePP(ydl, speculative=True)
        info = ydl.extract_info(link, download=False, process=False)
        ydl.remember_formats(info)
    return "prepared"


def run(job):
    link = job["url"]
    options = parse_options(
        ["--ignore-config", "--no-cache-dir", *job["args"]]
    ).ydl_opts
    with Session(options) as ydl:
        ydl.link = link
        ydl.target = job["target"]
        ydl.automatic = job["automatic"]
        ydl.token = job["token"]
        ydl.direct = False
        gate = AsterPipelinePP(ydl)
        ydl.add_post_processor(gate, when="before_dl")
        try:
            expiry, data = cache.get(link, (0, None))
            if expiry > time.monotonic() and not options.get("writesubtitles"):
                # A cache hit must not extend the lifetime of signed stream URLs.
                print("Aster: cached formats")
                try:
                    result = YoutubeDL.process_ie_result(ydl, json.loads(data))
                except Exception as error:
                    if "HTTP Error 403" not in str(
                        error
                    ) and "HTTP Error 410" not in str(error):
                        raise
                    cache.pop(link, None)
                    raise StaleFormats from error
            else:
                cache.pop(link, None)
                result = ydl.extract_info(link)
            if not result or ydl._download_retcode:
                raise RuntimeError("Download failed")
            return "direct" if ydl.direct else "saved"
        except BaseException:
            cache.pop(link, None)
            raise
        finally:
            for key in ("slot", "pool", "processor"):
                handle = getattr(gate, key, None)
                if handle:
                    handle.close()


print("ASTER_READY", flush=True)
for line in sys.stdin:
    job = json.loads(line)
    try:
        try:
            status = prefetch(job) if job.get("prefetch") else run(job)
        except StaleFormats:
            status = run(job)
    except (Exception, SystemExit) as error:
        print("ERROR:", error)
        status = "error"
    print("\n" + job["token"] + " " + status, flush=True)
    del job
