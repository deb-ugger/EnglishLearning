"""Fetch and verify the Android SDK packages used by the direct APK builder."""

import hashlib
import shutil
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

import requests


BASE_URL = "https://dl.google.com/android/repository/"
BUILD = Path(__file__).resolve().parents[1] / ".build"
SDK = BUILD / "sdk"


def repository(name):
    response = requests.get(BASE_URL + name, timeout=45)
    response.raise_for_status()
    return ElementTree.fromstring(response.content)


def install(index, package, folder):
    if folder.is_dir():
        return
    entry = next(item for item in index.findall("remotePackage") if item.get("path") == package)
    archive = next(item.find("complete") for item in entry.findall("archives/archive")
                   if item.findtext("host-os") in (None, "windows")
                   and item.findtext("host-arch") in (None, "x86_64", "x64"))
    name = archive.findtext("url")
    print(f"Downloading {name} ({archive.findtext('size')} bytes)", flush=True)
    bundle = BUILD / name
    digest = hashlib.sha1() if len(archive.findtext("checksum")) == 40 else hashlib.sha256()
    with requests.get(BASE_URL + name, timeout=(25, 90), stream=True) as response:
        response.raise_for_status()
        with bundle.open("wb") as file:
            for chunk in response.iter_content(1024 * 1024):
                digest.update(chunk)
                file.write(chunk)
    if digest.hexdigest() != archive.findtext("checksum"):
        raise ValueError(f"Checksum mismatch for {name}")
    staging = BUILD / (name + ".unpacked")
    with ZipFile(bundle) as archive_file:
        archive_file.extractall(staging)
    children = list(staging.iterdir())
    folder.parent.mkdir(parents=True, exist_ok=True)
    shutil.move(str(children[0] if len(children) == 1 and children[0].is_dir() else staging), str(folder))
    if staging.exists():
        staging.rmdir()
    bundle.unlink()
    print(f"Ready: {package}", flush=True)


if __name__ == "__main__":
    BUILD.mkdir(parents=True, exist_ok=True)
    main = repository("repository2-3.xml")
    with ThreadPoolExecutor() as pool:
        pending = [pool.submit(install, main, "build-tools;35.0.0", SDK / "build-tools/35.0.0"),
                   pool.submit(install, main, "platforms;android-35", SDK / "platforms/android-35")]
        for operation in pending:
            operation.result()
