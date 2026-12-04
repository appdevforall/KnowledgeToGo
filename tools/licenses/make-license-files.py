#!/usr/bin/env python3
"""K2GO-605: write the license texts for the open-source licenses screen.

The AboutLibraries Gradle plugin runs in offline mode, so it does not fetch license texts.
This script writes one JSON file per license into controller/app/config/licenses/. The plugin
adds the text ("content") to every library that uses that license.

Run it again only when a new license id is necessary:

    python3 tools/licenses/make-license-files.py

The texts come from the SPDX license list (https://github.com/spdx/license-list-data).
The output is ASCII (json.dumps escapes other characters).
"""
import json
import os
import re
import urllib.request

HASH = re.compile(r"[0-9a-f]{32}")
SPDX_TEXT = "https://raw.githubusercontent.com/spdx/license-list-data/main/text/{}.txt"

# hash (the id that the library entries use) -> (SPDX text id, display name)
# "GPL-2.0" and "GPL-3.0": the upstream gives the GPL text but does not say "only" or "or later".
LICENSES = {
    "0BSD": ("0BSD", "BSD Zero Clause License"),
    "AGPL-3.0-or-later": ("AGPL-3.0-or-later", "GNU Affero General Public License v3.0 or later"),
    "Apache-2.0": ("Apache-2.0", "Apache License 2.0"),
    "BSD-2-Clause": ("BSD-2-Clause", "BSD 2-Clause License"),
    "BSD-3-Clause": ("BSD-3-Clause", "BSD 3-Clause License"),
    "CC-BY-4.0": ("CC-BY-4.0", "Creative Commons Attribution 4.0"),
    "CC-BY-NC-SA-4.0": ("CC-BY-NC-SA-4.0", "Creative Commons Attribution-NonCommercial-ShareAlike 4.0"),
    "GPL-2.0": ("GPL-2.0-only", "GNU General Public License v2.0"),
    "GPL-2.0-only": ("GPL-2.0-only", "GNU General Public License v2.0 only"),
    "GPL-2.0-or-later": ("GPL-2.0-or-later", "GNU General Public License v2.0 or later"),
    "GPL-3.0": ("GPL-3.0-only", "GNU General Public License v3.0"),
    "GPL-3.0-only": ("GPL-3.0-only", "GNU General Public License v3.0 only"),
    "GPL-3.0-or-later": ("GPL-3.0-or-later", "GNU General Public License v3.0 or later"),
    "ISC": ("ISC", "ISC License"),
    "LGPL-2.1-or-later": ("LGPL-2.1-or-later", "GNU Lesser General Public License v2.1 or later"),
    "LGPL-3.0-or-later": ("LGPL-3.0-or-later", "GNU Lesser General Public License v3.0 or later"),
    "MIT": ("MIT", "MIT License"),
    "MPL-2.0": ("MPL-2.0", "Mozilla Public License 2.0"),
    "ODbL-1.0": ("ODbL-1.0", "Open Data Commons Open Database License 1.0"),
    "OFL-1.1": ("OFL-1.1", "SIL Open Font License 1.1"),
    "OpenSSL": ("OpenSSL", "OpenSSL License and SSLeay License"),
    "PHP-3.01": ("PHP-3.01", "PHP License 3.01"),
    "X11-distribute-modifications-variant": (
        "X11-distribute-modifications-variant", "X11 License (ncurses variant)"),
    "Zlib": ("Zlib", "zlib License"),
    # The plugin names these licenses by a hash of the POM license. Give them their text.
    # Bouncy Castle: the Bouncy Castle Licence is the MIT text.
    "73252b46f36df25ef51a7994de439aea": ("MIT", "Bouncy Castle Licence (MIT)"),
    # spake2-android: GNU LGPL v3.0.
    "e423c1de10944d4415332fec724b31c9": ("LGPL-3.0-or-later", "GNU Lesser General Public License v3.0 or later"),
}


def main():
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    out = os.path.join(root, "controller", "app", "config", "licenses")
    os.makedirs(out, exist_ok=True)
    for key, (spdx, name) in sorted(LICENSES.items()):
        with urllib.request.urlopen(SPDX_TEXT.format(spdx), timeout=60) as r:
            text = r.read().decode("utf-8").strip() + "\n"
        entry = {
            "hash": key,
            # Show the id that the entries use: "GPL-3.0" stays "GPL-3.0", not "GPL-3.0-only".
            "spdxId": spdx if HASH.fullmatch(key) else key,
            "name": name,
            "url": "https://spdx.org/licenses/{}.html".format(spdx),
            "content": text,
        }
        with open(os.path.join(out, key + ".json"), "w", encoding="ascii", newline="\n") as f:
            json.dump(entry, f, indent=2, ensure_ascii=True)
            f.write("\n")
        print("wrote", key)


if __name__ == "__main__":
    main()
