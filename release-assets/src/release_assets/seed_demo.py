"""Seed a representative Sleeves Up history into a copied `record.sqlite`.

Demo data for both stores' screenshots. Shapes it to show what the app actually does:
a handful of missed days so the split is not a flat 100%, sessions starting across
the morning, afternoon and evening so the start-time split has all three slices,
days of one, two and three blocks so the sessions-per-day split has all three, and
an open session today so the gauge is running. Two more habits get a lighter record of
their own, so the Habits screen and the switcher have rows; nothing on screen compares them.

Day *lengths* are still varied, but nothing renders them any more — the calendar is
one mark per day shown up, whether it held 45 minutes or nine hours. They vary here
only so the hours charts are not a flat line.

Usage: uv run --project release-assets seed-demo <path-to-record> [en-GB|ar] [YYYY-MM-DD [HH:MM|none]]  (the `record.sqlite`
of either app, opened once, so its tables, triggers and seed habit exist). The date moves TODAY, and
the time is when today's open session started, or `none` for no open session (the Habits screen locks
while one runs); the iOS simulator keeps the Mac's clock, so its record is built around the capture
day. The rows are `docs/app-data.md`'s, and the record's own triggers check them as they go in.
"""
import hashlib
import random
import uuid
import sqlite3
import sys
from datetime import date, datetime, timedelta, timezone

ZONE = "Asia/Dubai"                        # the zone every session is checked in under
TZ = timezone(timedelta(hours=4))          # its offset, which never changes
TODAY = date(2026, 8, 28)
OPEN_AT = (15, 12)                         # today's running session started here; None for none
# The first of the *previous* month, rather than a fixed number of days back: the summary
# screenshot's caption states a figure for a whole calendar month, so a window opening on the
# 2nd would assert it over one day fewer than the month has. This tracks TODAY on its own; the
# seed below does not, and has to be re-searched whenever TODAY moves.
START = (TODAY.replace(day=1) - timedelta(days=1)).replace(day=1)
MISS_CHANCE = {5: 0.55, 6: 0.65}           # Sat/Sun are the days most often skipped
WEEKDAY_MISS = 0.10
# Habit names per listing language, keyed by the screenshot set's folder; only the names change, so
# both sets show the same record. "en-GB" first: the seed habit, then OTHER_HABITS in order.
NAMES = {
    "en-GB": ("Writing", "Gym", "Guitar"),
    "ar": ("الكتابة", "الرياضة", "الغيتار"),
}

# The seed habit's reminder, then per other habit: days a week it is usually done, session start
# range, length range (minutes), and its reminder. No two habits may share a reminder time.
SEED_REMINDER = "09:00"
OTHER_HABITS = (
    ((0, 2, 4), (18 * 60, 19 * 60), (50, 80), "18:00"),
    ((1, 3, 5, 6), (20 * 60, 21 * 60 + 30), (20, 45), "20:00"),
)
# The record refuses deletes; these two guards are lifted while the old rows are replaced.
DELETE_GUARDS = ("sessions_no_delete", "habits_no_delete")

# Reproducible: same screenshots on a re-run. The seed is *searched*, not arbitrary: it is the one
# for which the summary month (START's) opens on a session and misses exactly MISSED days, the figure the summary
# screenshot's caption states. SEED is that seed for the default TODAY; any other TODAY takes the
# first seed from 0 that gives the same count (`search_seed`), and the caption's two numbers then
# follow the month's length.
SEED = 20260006
MISSED = 7


def uuid7(at: int, name: str) -> str:
    """A UUIDv7 for the instant `at`, its random bits fixed by `name`, so a re-run writes the same rows."""
    raw = bytearray(at.to_bytes(6, "big") + hashlib.md5(name.encode()).digest()[:10])
    raw[6] = raw[6] & 0x0F | 0x70
    raw[8] = raw[8] & 0x3F | 0x80
    return str(uuid.UUID(bytes=bytes(raw)))


def millis(d: date, hour: int, minute: int) -> int:
    return int(datetime(d.year, d.month, d.day, hour, minute, tzinfo=TZ).timestamp() * 1000)


def sessions_for(d: date):
    """Zero to three (start_min, end_min) pairs, as minutes past midnight."""
    if random.random() < MISS_CHANCE.get(d.weekday(), WEEKDAY_MISS):
        return []

    # A morning block almost always; an afternoon block usually; an evening block sometimes.
    blocks = []
    start = random.randint(8 * 60 + 30, 10 * 60 + 15)
    blocks.append((start, start + random.randint(75, 190)))

    if random.random() < 0.80:
        gap = random.randint(35, 80)
        start = blocks[-1][1] + gap
        blocks.append((start, start + random.randint(90, 210)))

    if random.random() < 0.30:
        gap = random.randint(90, 180)
        start = blocks[-1][1] + gap
        blocks.append((start, start + random.randint(45, 120)))

    return blocks


def build_rows(seed: int):
    """The seed habit's sessions, START to TODAY, drawn from `seed`."""
    random.seed(seed)
    rows = []
    d = START
    while d < TODAY:
        for start_min, end_min in sessions_for(d):
            started = millis(d, 0, 0) + start_min * 60_000
            stopped = millis(d, 0, 0) + end_min * 60_000
            rows.append((started, stopped, stopped - started, d.isoformat()))
        d += timedelta(days=1)

    # A few evenings, so the start-time split has a real third slice. The generator above starts
    # its blocks in the morning and early afternoon, so without these the evening slice is a
    # sliver and the chart reads as if the app could not see one.
    # Each one replaces that day's rows and therefore *forces* a session there, so they fall on
    # weekdays only: forcing one onto a weekend would contradict MISS_CHANCE and the missed days the
    # calendar is here to show. The seed search above counts them as days shown up rather than
    # assuming they are free.
    for d in evening_days():
        rows = [r for r in rows if r[3] != d.isoformat()]
        for s, e in ((9 * 60 + 20, 12 * 60 + 40), (19 * 60 + 30, 22 * 60 + 15)):
            started, stopped = millis(d, 0, 0) + s * 60_000, millis(d, 0, 0) + e * 60_000
            rows.append((started, stopped, stopped - started, d.isoformat()))

    # Today: two closed sessions, then one still running — the gauge counts up from it and
    # the primary action reads Check Out. A closed one ending after the open one starts is left out,
    # so an early open session (the iOS simulator's clock, just past midnight) has nothing after it.
    key = TODAY.isoformat()
    for s, e in ((9 * 60 + 5, 11 * 60 + 20), (12 * 60 + 15, 14 * 60 + 5)):
        if OPEN_AT is not None and e > OPEN_AT[0] * 60 + OPEN_AT[1]:
            continue
        started, stopped = millis(TODAY, 0, 0) + s * 60_000, millis(TODAY, 0, 0) + e * 60_000
        rows.append((started, stopped, stopped - started, key))
    if OPEN_AT is not None:
        rows.append((millis(TODAY, *OPEN_AT), None, None, key))
    return rows


def evening_days():
    """The four Wednesdays before TODAY, and four Fridays five weeks back or later, all inside the
    record, so they reach into both months."""
    wednesday = TODAY - timedelta(days=(TODAY.weekday() - 2) % 7 or 7)
    friday = TODAY - timedelta(days=35)
    friday -= timedelta(days=(friday.weekday() - 4) % 7)
    while friday - timedelta(days=21) < START:
        friday += timedelta(days=7)
    return [day - timedelta(days=7 * week) for day in (wednesday, friday) for week in range(4)]


def missed_in(rows) -> int:
    """Days of START's month with no session: the summary screenshot's month."""
    shown = {r[3] for r in rows}
    month, d, missed = START.month, START, 0
    while d.month == month:
        missed += d.isoformat() not in shown
        d += timedelta(days=1)
    return missed


def fits(rows) -> bool:
    """MISSED days missed, and a session on START itself: the app counts a record from its first
    session, so a month opening on a gap would be tracked from a later day and the caption's two
    numbers would both be wrong."""
    return missed_in(rows) == MISSED and START.isoformat() in {r[3] for r in rows}


def search_seed() -> int:
    """SEED where it fits, else the first seed from 0 that does."""
    if fits(build_rows(SEED)):
        return SEED
    return next(seed for seed in range(100_000) if fits(build_rows(seed)))


def main(db_path: str, locale: str) -> None:
    demo_habit, *other_names = NAMES[locale]
    seed = search_seed()
    rows = build_rows(seed)

    conn = sqlite3.connect(db_path)
    # The app names this row in its settings, so it keeps its id.
    first = conn.execute("SELECT id FROM habits ORDER BY created_at, id LIMIT 1").fetchone()
    if first is None:
        raise SystemExit(f"{db_path} holds no habit: open the app once before copying its record")
    habit_id = first[0]
    guards = [
        conn.execute("SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = ?", (name,)).fetchone()[0]
        for name in DELETE_GUARDS
    ]
    for name in DELETE_GUARDS:
        conn.execute(f"DROP TRIGGER {name}")
    for table in ("nudge_events", "nudges", "session_meta", "sessions", "outbox"):
        conn.execute(f"DELETE FROM {table}")
    conn.execute("DELETE FROM habits WHERE id <> ?", (habit_id,))
    for guard in guards:
        conn.execute(guard)

    # Named here because the app holds the seed habit unnamed until the first-run naming step asks,
    # and a screenshot run that opens on that step shows none of the record. Created first, since
    # habits list oldest first.
    created = millis(START, 7, 0)
    conn.execute(
        "UPDATE habits SET name = ?, status = 'active', reminder_time = ?, created_at = ?, updated_at = ? WHERE id = ?",
        (demo_habit, SEED_REMINDER, created, created, habit_id),
    )
    for started, stopped, _, _ in rows:
        insert_session(conn, habit_id, demo_habit, started, stopped)
    other_rows = other_habits(conn, other_names)
    conn.commit()
    conn.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    days = len({r[3] for r in rows})
    closed = [r for r in rows if r[2] is not None]
    print(f"seed {seed}: {len(rows)} sessions across {days} days, plus {other_rows} for {len(OTHER_HABITS)} "
          f"other habits ({START} .. {TODAY}), {START:%B} {missed_in(rows)} missed, longest day "
          f"{max(sum(x[2] for x in closed if x[3] == k) for k in {r[3] for r in closed}) / 3_600_000:.1f}h")
    conn.close()


def insert_session(conn, habit_id: str, name: str, started: int, ended: int | None) -> None:
    """A session and its meta row; `ended` None leaves it open. The device ids stay null."""
    session_id = uuid7(started, name)
    conn.execute(
        "INSERT INTO sessions (id, habit_id, started_at, ended_at, time_zone) VALUES (?, ?, ?, ?, ?)",
        (session_id, habit_id, started, ended, ZONE),
    )
    closed = ended is not None
    conn.execute(
        "INSERT INTO session_meta (session_id, start_source, end_reason, end_source) VALUES (?, 'in_app', ?, ?)",
        (session_id, "checked_out" if closed else None, "in_app" if closed else None),
    )


def other_habits(conn, names) -> int:
    """The extra habits and their closed sessions, from a Random of their own: drawing from the
    module's generator would shift the sequence the searched seed above depends on."""
    rng = random.Random(20261020)
    count = 0
    created = millis(START, 8, 0)
    for (weekdays, (start_lo, start_hi), (len_lo, len_hi), reminder), name in zip(OTHER_HABITS, names):
        habit_id = uuid7(created, name)
        conn.execute(
            "INSERT INTO habits (id, name, status, reminder_time, snooze_duration, created_at, updated_at) "
            "VALUES (?, ?, 'active', ?, 'PT10M', ?, ?)",
            (habit_id, name, reminder, created, created),
        )
        created += 60_000
        d = START
        while d < TODAY:
            if d.weekday() in weekdays and rng.random() < 0.8:
                started = millis(d, 0, 0) + rng.randint(start_lo, start_hi) * 60_000
                insert_session(conn, habit_id, name, started, started + rng.randint(len_lo, len_hi) * 60_000)
                count += 1
            d += timedelta(days=1)
    return count


def run():
    global TODAY, START, OPEN_AT
    if len(sys.argv) > 3:
        TODAY = date.fromisoformat(sys.argv[3])
        START = (TODAY.replace(day=1) - timedelta(days=1)).replace(day=1)
    if len(sys.argv) > 4:
        OPEN_AT = None if sys.argv[4] == "none" else tuple(int(part) for part in sys.argv[4].split(":"))
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "en-GB")
