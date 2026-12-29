import sys
from minidump.minidumpfile import MinidumpFile
m = MinidumpFile.parse(sys.argv[1])
mods = [(x.baseaddress, x.size, x.name) for x in m.modules.modules]
def where(a):
    for b, s, n in mods:
        if b <= a < b + s: return "%s+%x" % (n.split("/")[-1], a - b)
print("DUMP", sys.argv[1])
if m.exception:
    for e in m.exception.exception_records:
        r = e.ExceptionRecord
        print("CODE", r.ExceptionCode_raw, "AT", where(r.ExceptionAddress), "THREAD", e.ThreadId)
        for t in m.threads.threads:
            if t.ThreadId != e.ThreadId: continue
            rd = m.get_reader()
            base = t.Stack.StartOfMemoryRange
            data = rd.read(base, min(t.Stack.MemoryLocation.DataSize, 60000))
            seen = 0
            for i in range(0, len(data) - 8, 8):
                w = where(int.from_bytes(data[i:i+8], "little"))
                if w and seen < 60:
                    print("  ", w); seen += 1
