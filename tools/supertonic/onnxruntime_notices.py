"""Writes the licenses screen's entry for the minimal ONNX Runtime, from ONNX Runtime's source.

The AAR comes from this repository's release rather than Maven, so AboutLibraries can't find its
license. The entry has ONNX Runtime's MIT license followed by its third-party notices.

    python -I tools/supertonic/onnxruntime_notices.py <onnxruntime source at the release's tag>
"""

import json
import sys
from pathlib import Path

CONFIG = Path(__file__).resolve().parents[2] / "app" / "config"
LICENSE_ID = "onnxruntime-notices"


def main() -> None:
    src = Path(sys.argv[1])
    version = (src / "VERSION_NUMBER").read_text().strip()
    content = (src / "LICENSE").read_text(encoding="utf-8").strip()
    notices = (src / "ThirdPartyNotices.txt").read_text(encoding="utf-8").strip()

    library = {
        "uniqueId": "com.microsoft.onnxruntime:onnxruntime-android",
        "artifactVersion": version,
        "name": "ONNX Runtime",
        "description": "Runs the Supertonic voice. A minimal build with only the operators it uses.",
        "website": "https://onnxruntime.ai",
        "developers": [{"name": "Microsoft Corporation"}],
        "scm": {"url": "https://github.com/microsoft/onnxruntime"},
        "licenses": [LICENSE_ID],
    }
    # AboutLibraries matches a library's licenses to the hash of a license
    license_ = {
        "hash": LICENSE_ID,
        "name": "MIT License, with third-party notices",
        "url": f"https://github.com/microsoft/onnxruntime/blob/v{version}/ThirdPartyNotices.txt",
        "content": f"{content}\n\n\n{notices}\n",
    }
    for folder, name, data in (("libraries", "onnxruntime", library), ("licenses", LICENSE_ID, license_)):
        target = CONFIG / folder / f"{name}.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        print(f"Wrote {target}")


if __name__ == "__main__":
    main()
