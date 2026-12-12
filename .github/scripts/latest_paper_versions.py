"""Print the newest Paper API build of every Minecraft release from 26.1 on, as a JSON list.

Release candidates and pre-releases (for example 26.4-rc-1) are skipped.
"""

import json
import re
import sys
import urllib.request

METADATA_URL = (
    "https://repo.papermc.io/repository/maven-public/"
    "io/papermc/paper/paper-api/maven-metadata.xml"
)
MIN_MINECRAFT = (26, 1)
BUILD = re.compile(r"^(\d+(?:\.\d+)+)\.build\.(\d+)-\w+$")


def main() -> None:
    with urllib.request.urlopen(METADATA_URL, timeout=30) as response:
        metadata = response.read().decode("utf-8")

    latest = {}
    for version in re.findall(r"<version>([^<]+)</version>", metadata):
        match = BUILD.match(version)
        if not match:
            continue
        minecraft = tuple(int(part) for part in match.group(1).split("."))
        build = int(match.group(2))
        if minecraft >= MIN_MINECRAFT and build > latest.get(minecraft, (-1, ""))[0]:
            latest[minecraft] = (build, version)

    if not latest:
        sys.exit("No Paper API builds found in " + METADATA_URL)
    print(json.dumps([latest[minecraft][1] for minecraft in sorted(latest)]))


if __name__ == "__main__":
    main()
