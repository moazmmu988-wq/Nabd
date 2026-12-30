#!/usr/bin/env python3
"""Write the app's own log preference file with sixty real-looking lines.

The log is a SharedPreferences string holding a JSON array, newest first, each line
"dd/MM HH:mm:ss · kind · what happened". Commands carry " → " so the home screen's
«آخر الأوامر» strip reads them back; a few of them are deliberately long, because the strip has
one line and an ellipsis, and that is exactly what needs looking at.

Usage: hunt-seed-log.py <output path, e.g. /tmp/nabd_log.xml>
"""
import json
import sys
from xml.sax.saxutils import escape

out = sys.argv[1]

long_commands = [
    "فكرني بكرة الساعة تسعة الصبح إني أروح الصيدلية أجيب الدوا بتاع الضغط وأعدي على البنك",
    "افتح واتساب وابعت لمحمد إني هتأخر نص ساعة عن الميعاد بتاع النهاردة",
    "دفعت ألف وميتين وخمسين جنيه في مطعم السمكة اللي جنب الكوبري عشاء للقرايب",
]
results = [
    "مصروف 1,250 ج.م — طعام ومشروبات",
    "تذكير بكرة ٩:٠٠ الصبح",
    "فتحت واتساب ومحمد في قايمة المحادثات",
]
kinds = ["تم", "مرفوض", "لمسة", "صوت", "مؤشر", "دايرة", "إشعارات", "بحث"]

lines = []
for i in range(60):
    minute = (59 - i) % 60
    hour = 9 + (59 - i) // 60
    stamp = "30/12 %02d:%02d:%02d" % (hour, minute, i % 60)
    if i % 3 == 0:
        j = i // 3 % len(long_commands)
        lines.append("%s · تم · %s → %s" % (stamp, long_commands[j], results[j]))
    else:
        kind = kinds[i % len(kinds)]
        body = "حاجة حصلت على التليفون رقم %d والكلام ده كله على الجهاز ومش بيطلع منه حاجة" % (i + 1)
        lines.append("%s · %s · %s" % (stamp, kind, body))

payload = json.dumps(lines, ensure_ascii=False)
xml = (
    "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
    "<map>\n"
    "    <string name=\"lines\">" + escape(payload) + "</string>\n"
    "</map>\n"
)
with open(out, "w", encoding="utf-8") as f:
    f.write(xml)
print("seeded %d log lines" % len(lines))
