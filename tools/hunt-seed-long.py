#!/usr/bin/env python3
"""Fill the app's own database with the awkward content a person really produces.

Long note, long task, long reminder, a seven-figure amount, more rows than fit on one screen,
and an income so the expenses tab shows a balance. Run on the pulled nabd.db, then push it back.

Usage: hunt-seed-long.py <path to nabd.db>
"""
import sqlite3
import sys
import time

path = sys.argv[1]
now = int(time.time() * 1000)
db = sqlite3.connect(path)

long_note = "عشاء عائلي في مطعم السمكة اللي جنب الكوبري مع كل القرايب والحلويات والطلبات الزيادة"
long_task = "أراجع عرض المشروع النهائي مع المهندس وأبعت الملاحظات قبل الاجتماع الصبح بدري"
long_rem = "موعد دكتور الأسنان في العيادة الجديدة اللي في شارع التسعين بعد صلاة العصر"

# the seven-figure one first, so it is the newest row and the KPI picks it up
db.execute(
    "INSERT INTO tx(amount,note,cat,type,ts) VALUES(?,?,?,?,?)",
    (1250000, long_note, "طعام ومشروبات", "EXPENSE", now),
)
for i in range(9):
    db.execute(
        "INSERT INTO tx(amount,note,cat,type,ts) VALUES(?,?,?,?,?)",
        (35 + i * 45, "مصروف رقم %d" % (i + 1), "مواصلات" if i % 2 else "طعام ومشروبات", "EXPENSE", now - (i + 1) * 60000),
    )
db.execute(
    "INSERT INTO task(title,high,done,ts) VALUES(?,?,?,?)", (long_task, 1, 0, now)
)
db.execute(
    "INSERT INTO task(title,high,done,ts) VALUES(?,?,?,?)", ("أجدد اشتراك الجيم", 0, 1, now - 60000)
)
db.execute(
    "INSERT INTO task(title,high,done,ts) VALUES(?,?,?,?)", ("أشتري شاحن", 0, 0, now - 120000)
)
db.execute(
    "INSERT INTO rem(title,timeLabel,at,ts) VALUES(?,?,?,?)", (long_rem, "بكرة ٩:٠٠ الصبح", now + 86400000, now)
)
db.execute(
    "INSERT INTO rem(title,timeLabel,at,ts) VALUES(?,?,?,?)", ("مكالمة البنك", "النهاردة ٣:٣٠ العصر", now + 7200000, now)
)
db.execute("INSERT OR REPLACE INTO meta(k,v) VALUES('income','18500')")
db.commit()
print("seeded long rows: 10 expenses, 3 tasks, 2 reminders, income 18500")
