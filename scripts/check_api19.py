"""Check direct framework references in an APK. Requires androguard 4.1.4.

Run from the repository root after :mobile:assembleDebug. This checks the SDK's
public API database, not reflection, JNI, resource qualifiers or code reachability.
"""

import argparse
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile

from androguard.core.dex import DEX
from loguru import logger


PROJECT_PACKAGES = ("Lcom/shihab/", "Lcom/shilapi/", "Lcom/anwsdk/", "Lcom/hsae/", "Ljackpal/", "Ljavax/jmdns/")


def read_api(path):
    levels = {}
    parents = {}
    for cls in ET.parse(path).iter("class"):
        owner = "L" + cls.attrib["name"] + ";"
        since = cls.get("since", "1")
        levels[owner] = int(since.split(".")[0])
        for item in cls:
            if item.tag == "extends":
                parents[owner] = "L" + item.attrib["name"] + ";"
            elif item.tag in ("field", "method"):
                levels[owner, item.attrib["name"]] = int(item.get("since", since).split(".")[0])
    return levels, parents


def scan(dex, levels, parents):
    refs = {}
    for i in range(dex.header.method_ids_size):
        owner, name, proto = dex.get_cm_method(i)
        refs["method", i] = owner, name + "".join(proto).replace(" ", "")
    for i in range(dex.header.field_ids_size):
        owner, _, name = dex.get_cm_field(i)
        refs["field", i] = owner, name

    def requirement(owner, name):
        version = levels.get(owner, 0)
        # Follow platform inheritance only. Project classes may implement their
        # own compatibility overloads with the same name as later Android APIs.
        while owner in levels and name:
            if (owner, name) in levels:
                return max(version, levels[owner, name])
            owner = parents.get(owner)
        return version

    later = {}
    for key, (owner, name) in refs.items():
        version = requirement(owner, name)
        if version > 19:
            later[key] = (version, owner + "->" + name)
    for cls in dex.get_classes():
        caller = cls.get_name()
        types = {cls.get_superclassname(), *cls.get_interfaces()}
        for member in (*cls.get_fields(), *cls.get_methods()):
            types.update(re.findall(r"L[^;]+;", member.get_descriptor()))
        for typ in types:
            if levels.get(typ, 0) > 19:
                yield caller, levels[typ], typ
        for method in cls.get_methods():
            for ins in method.get_instructions():
                op = ins.get_op_value()
                if 0x6E <= op <= 0x72 or 0x74 <= op <= 0x78:
                    ref = later.get(("method", ins.get_ref_kind()))
                elif 0x52 <= op <= 0x6D:
                    ref = later.get(("field", ins.get_ref_kind()))
                elif op in (0x1C, 0x1F, 0x20, 0x22, 0x23, 0x24, 0x25):
                    typ = dex.get_cm_type(ins.get_ref_kind()).lstrip("[")
                    ref = (levels[typ], typ) if levels.get(typ, 0) > 19 else None
                else:
                    continue
                if ref:
                    yield caller, *ref


def main():
    logger.disable("androguard")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", nargs="?", default="mobile/build/outputs/apk/debug/mobile-debug.apk")
    parser.add_argument("--api-xml", type=Path)
    parser.add_argument("--show-dependencies", action="store_true")
    args = parser.parse_args()
    roots = [os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT"),
             Path(os.getenv("LOCALAPPDATA", "")) / "Android/Sdk", Path.home() / "Android/Sdk"]
    local = Path("local.properties")
    if local.is_file():
        for line in local.read_text(encoding="utf-8", errors="replace").splitlines():
            if line.strip().startswith("sdk.dir="):
                roots.insert(0, line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\"))
    paths = [Path(root) / "platforms/android-37/data/api-versions.xml" for root in roots if root]
    xml = args.api_xml or next((path for path in paths if path.is_file()), None)
    if not xml or not xml.is_file():
        parser.error("Pass --api-xml with a path to the SDK's api-versions.xml")
    levels, parents = read_api(xml)
    hits = set()
    own_classes = 0
    with ZipFile(args.apk) as apk:
        for name in apk.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                dex = DEX(apk.read(name))
                own_classes += sum(c.get_name().startswith(PROJECT_PACKAGES) for c in dex.get_classes())
                hits.update(scan(dex, levels, parents))
    if not own_classes:
        parser.error("No 75Play classes found. Check the APK and obfuscation settings.")
    violations = 0
    for caller, version, target in sorted(hits):
        own = caller.startswith(PROJECT_PACKAGES)
        if own or args.show_dependencies:
            print(f"{caller} -> API {version} {target}")
        violations += own
    print(f"75Play classes: {own_classes}, API >19 references: {violations}, "
          f"other packages: {len(hits) - violations}")
    return int(violations != 0)


if __name__ == "__main__":
    sys.exit(main())
