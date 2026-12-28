"""Packs a MusicXML score for the app and leaves out what the app works out for itself, such as places on the paper."""
import xml.etree.ElementTree as xml
import zipfile

DROPPED = {
    "defaults", "credit", "print", "beam", "stem", "notehead", "instrument", "level", "footnote", "midi-device", "midi-instrument",
    "score-instrument", "part-name-display", "part-abbreviation", "part-abbreviation-display", "supports", "measure-style", "transpose",
}
KEPT = {"id", "type", "number", "size", "tempo", "dynamics", "direction", "times", "print-object", "version"}
CONTAINER = '<container><rootfiles><rootfile full-path="score.musicxml"/></rootfiles></container>'


def slim(element):
    for child in list(element):
        if child.tag in DROPPED or child.tag == "words" and "@" in (child.text or ""):
            element.remove(child)
        else:
            slim(child)
    element.attrib = {name: value for name, value in element.attrib.items() if name in KEPT}
    if len(element):
        element.text = None
    element.tail = None


def pack(source, target):
    """Returns the number of notes. The rights and the source stay in the file."""
    with zipfile.ZipFile(source) as archive:
        name = next(n for n in archive.namelist() if n.endswith((".musicxml", ".xml")) and not n.startswith("META-INF"))
        root = xml.fromstring(archive.read(name))
    slim(root)
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for path, data in (("META-INF/container.xml", CONTAINER.encode()), ("score.musicxml", xml.tostring(root, encoding="utf-8", xml_declaration=True))):
            archive.writestr(zipfile.ZipInfo(path, (1980, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED, 9)
    return sum(1 for _ in root.iter("pitch"))
