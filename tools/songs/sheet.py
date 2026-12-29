"""Packs a MusicXML score for the app and leaves out what the app works out for itself, such as places on the paper."""
import re
import xml.etree.ElementTree as xml
import zipfile

DROPPED = {
    "defaults", "credit", "print", "beam", "stem", "notehead", "instrument", "level", "footnote", "midi-device", "midi-instrument",
    "score-instrument", "part-name-display", "part-abbreviation", "part-abbreviation-display", "supports", "measure-style", "transpose",
}
KEPT = {"id", "type", "number", "size", "tempo", "dynamics", "direction", "times", "print-object", "version"}
CONTAINER = '<container><rootfiles><rootfile full-path="score.musicxml"/></rootfiles></container>'


def says(text):
    """Whether words are for the reader. Signs of a music font and stray marks of a scan are not."""
    text = re.sub("<[^>]*>[^<]*<[^>]*>", "", text or "")
    return "@" not in text and "slap" not in text.lower() and len(re.findall(r"[^\W\d_]", text)) > 1 and not any("\ue000" <= c <= "\uf8ff" for c in text)


def slim(element):
    for child in list(element):
        if child.tag in DROPPED or child.tag == "words" and not says(child.text):
            element.remove(child)
        else:
            slim(child)
    element.attrib = {name: value for name, value in element.attrib.items() if name in KEPT}
    if len(element):
        element.text = None
    element.tail = None


def at_tempo(root, tempo):
    """Moves the speed of the whole score, so that it begins with [tempo] quarter notes per minute."""
    said = [s for s in root.iter("sound") if s.get("tempo")]
    if not said:
        first = root.find("part/measure")
        said = [xml.SubElement(first, "sound", tempo=str(tempo))]
        first.remove(said[0])
        first.insert(1 if first.find("attributes") is not None else 0, said[0])
    factor = tempo / float(said[0].get("tempo"))
    for sound in said:
        sound.set("tempo", f"{float(sound.get('tempo')) * factor:.4g}")


def pack(source, target, tempo=None):
    """Returns the number of notes. The rights and the source stay in the file."""
    with zipfile.ZipFile(source) as archive:
        name = next(n for n in archive.namelist() if n.endswith((".musicxml", ".xml")) and not n.startswith("META-INF"))
        root = xml.fromstring(archive.read(name))
    slim(root)
    if tempo:
        at_tempo(root, tempo)
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for path, data in (("META-INF/container.xml", CONTAINER.encode()), ("score.musicxml", xml.tostring(root, encoding="utf-8", xml_declaration=True))):
            archive.writestr(zipfile.ZipInfo(path, (1980, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED, 9)
    return sum(1 for _ in root.iter("pitch"))
