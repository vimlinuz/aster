"""Queue gates shared by Aster's private yt-dlp processes."""

import fcntl
import time
from email.utils import parsedate_to_datetime
from pathlib import Path

from yt_dlp.networking.exceptions import HTTPError
from yt_dlp.postprocessor.common import PostProcessor

# Installed as plugins/aster/yt_dlp_plugins/postprocessor/aster_pipeline.py.
ROOT = Path(__file__).resolve().parents[2]


def lock(name, flags=fcntl.LOCK_EX):
    handle = (ROOT / name).open("a+")
    try:
        fcntl.flock(handle, flags)
    except BaseException:
        handle.close()
        raise
    return handle


def retry_seconds(value, now):
    try:
        return int(value)
    except (ValueError, TypeError):
        try:
            return parsedate_to_datetime(value).timestamp() - now
        except (ValueError, TypeError, OverflowError):
            return 0


def throttle(retry_after=None, rejected=False):
    # Serialize only admission, never the HTTP request or the sleep. Use separate
    # opens so flock also coordinates fragment threads inside the same process.
    with lock("throttle") as state:
        now = time.time()
        state.seek(0)
        try:
            until, penalty, probe = map(float, state.read().split())
        except ValueError:
            until, penalty, probe = 0, 0, 0
        if rejected:
            # A burst of simultaneous 429s counts as one rejection.
            if now >= until:
                penalty = min(300, penalty * 2) if now < until + 60 else 15
            until = max(until, now + max(15, penalty, retry_seconds(retry_after, now)))
        elif now < until:
            return until - now
        elif now >= until + 60:
            return 0
        else:
            # Stagger requests during recovery. Keep the recovery deadline
            # independent of successful requests so normal throughput resumes.
            if probe > now:
                return probe - now
            probe = now + 1
        state.truncate(0)
        state.write(f"{until} {penalty} {probe}")
        return max(0, until - now)


class _ProcessPP(PostProcessor):
    def __init__(self, gate):
        super().__init__(gate._downloader)
        self.gate = gate

    def run(self, info):
        self.gate.slot.close()
        self.gate.pool.close()
        self.to_screen("Aster: processing")
        self.gate.processor = lock("processor")
        return [], info


class AsterPipelinePP(PostProcessor):
    def __init__(self, downloader, speculative=False, **kwargs):
        super().__init__(downloader)
        self.speculative = speculative
        self.open_request = downloader.urlopen
        downloader.urlopen = self.request

    def request(self, req):
        for attempt in range(2):
            while delay := throttle():
                if self.speculative:
                    raise RuntimeError("Prefetch skipped during cooldown")
                if delay > 1:
                    self.to_screen("Aster: rate limited")
                time.sleep(delay)
            try:
                return self.open_request(req)
            except HTTPError as error:
                if error.status != 429:
                    raise
                throttle(error.response.headers.get("Retry-After"), rejected=True)
                self.to_screen("Aster: rate limited")
                if (
                    self.speculative
                    or attempt
                    or getattr(req, "method", "GET") not in ("GET", "HEAD")
                ):
                    raise
                error.close()

    def run(self, info):
        # An explicit bandwidth limit reserves the whole pool. Process exit
        # releases all locks even on cancellation or a failed extractor.
        limited = self._downloader.params.get("ratelimit")
        self.to_screen("Aster: prepared")
        self.pool = lock("pool", fcntl.LOCK_EX if limited else fcntl.LOCK_SH)
        while True:
            for name in ("transfer1", "transfer2"):
                try:
                    self.slot = lock(name, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    # Run before yt-dlp's dynamically added merger and fixups.
                    info.setdefault("__postprocessors", []).insert(0, _ProcessPP(self))
                    self.to_screen("Aster: transferring")
                    return [], info
                except BlockingIOError:
                    pass
            time.sleep(0.1)
