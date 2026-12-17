"""`update`: install the helper wheel from the app's GitHub release."""
import asyncio
import hashlib
from pathlib import Path

import pytest

from leitstand_iterm import updater
from leitstand_iterm.updater import UpdateError

WHEEL = "leitstand_iterm-0.8.0-py3-none-any.whl"
BODY = b"PK\x03\x04 fake wheel bytes"
BASE = "https://github.com/pepperonas/leitstand/releases/download/v0.9.0/"


def sums(*lines: str) -> bytes:
    return ("\n".join(lines) + "\n").encode()


def good_sums(body: bytes = BODY, name: str = WHEEL) -> bytes:
    return sums(f"{'a' * 64}  leitstand-v0.9.0.apk", f"{hashlib.sha256(body).hexdigest()}  {name}")


class Fake:
    def __init__(self, files: dict[str, bytes]):
        self.files = files
        self.urls: list[tuple[str, int]] = []
        self.installed: list[bytes] = []

    def fetch(self, url: str, cap: int) -> bytes:
        self.urls.append((url, cap))
        name = url.rsplit("/", 1)[1]
        if name not in self.files:
            raise UpdateError(f"not found: {name}")
        return self.files[name][: cap + 1]

    def install(self, path: Path) -> None:
        self.installed.append(path.read_bytes())


def run_update(fake: Fake, tag: str = "v0.9.0", current: str = "0.7.0") -> str:
    return updater.update(tag, fetch=fake.fetch, install=fake.install, current=current)


def test_good_wheel_is_installed():
    fake = Fake({"SHA256SUMS.txt": good_sums(), WHEEL: BODY})
    assert run_update(fake) == "0.8.0"
    assert fake.installed == [BODY]
    assert fake.urls[0][0] == BASE + "SHA256SUMS.txt"
    assert fake.urls[1][0] == BASE + WHEEL


@pytest.mark.parametrize("listing", [
    sums(f"{'a' * 64}  leitstand-v0.9.0.apk"),  # no wheel
    sums(f"{hashlib.sha256(BODY).hexdigest()}  {WHEEL}",
         f"{hashlib.sha256(BODY).hexdigest()}  leitstand_iterm-0.8.1-py3-none-any.whl"),  # two
    sums(f"{'0' * 64}  {WHEEL}"),  # wrong checksum
    sums(f"{hashlib.sha256(BODY).hexdigest()}  ../{WHEEL}"),  # path in the name
])
def test_bad_listing_installs_nothing(listing):
    fake = Fake({"SHA256SUMS.txt": listing, WHEEL: BODY})
    with pytest.raises(UpdateError):
        run_update(fake)
    assert fake.installed == []


def test_same_version_is_not_downloaded():
    fake = Fake({"SHA256SUMS.txt": good_sums(), WHEEL: BODY})
    assert run_update(fake, current="0.8.0") == "0.8.0"
    assert [u for u, _ in fake.urls] == [BASE + "SHA256SUMS.txt"]
    assert fake.installed == []


def test_oversized_wheel_is_refused():
    big = b"x" * (updater.MAX_BYTES + 1)
    fake = Fake({"SHA256SUMS.txt": good_sums(big), WHEEL: big})
    with pytest.raises(UpdateError):
        run_update(fake)
    assert fake.installed == []
    assert all(cap == updater.MAX_BYTES for _, cap in fake.urls)


@pytest.mark.parametrize("tag", ["latest", "v1.0.0/../x", "v1.0", "1.0.0", "v1.0.0?x=1", ""])
def test_only_release_tags(tag):
    fake = Fake({})
    with pytest.raises(UpdateError):
        run_update(fake, tag=tag)
    assert fake.urls == []


def test_install_failure_is_reported():
    fake = Fake({"SHA256SUMS.txt": good_sums(), WHEEL: BODY})

    def boom(path: Path) -> None:
        raise UpdateError("pip failed")
    with pytest.raises(UpdateError):
        updater.update("v0.9.0", fetch=fake.fetch, install=boom, current="0.7.0")


def test_one_update_at_a_time():
    assert updater.try_begin()
    try:
        assert not updater.try_begin()
    finally:
        updater.end()
    assert updater.try_begin()
    updater.end()
