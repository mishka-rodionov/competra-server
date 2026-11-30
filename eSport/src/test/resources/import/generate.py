#!/usr/bin/env python3
"""
Эталонные файлы импорта тренировок (спека training-plan-stages-3-4.md, раздел 6.4) и ожидания к ним.

Файлы синтетические: трек — петля вокруг выдуманной точки, пульс, каденс и мощность — формулы. Личных данных и
координат реальных людей нет. Устройство файлов повторяет то, как пишут часы:

- garmin-forerunner-run.fit — Garmin, заголовок 14 байт, поля разработчика, пауза таймера, 3 круга (ручной в середине);
- polar-vantage-ride.fit    — Polar, определения big-endian, заголовок 12 байт, мощность, набор считается по высотам;
- suunto-orienteering.fit   — Suunto, профиль спорта «Orienteering» при sport = running, точки без GPS, 5 ручных кругов;
- coros-triathlon.fit       — Coros, мультиспорт с переходами, сжатые заголовки времени;
- garmin-strength.fit       — Garmin, силовая без GPS и дистанции;
- strava-run.gpx            — Strava, пульс и каденс в TrackPointExtension, пауза разрывом точек;
- polar-flow-run.tcx        — Polar Flow, 2 круга, RunCadence в TPX;
- garmin-route.gpx          — маршрут без времени.

Ожидания (expectations.json) считаются здесь независимо от Kotlin по правилам спеки. Те же файлы и ожидания лежат в
competra-android (domain/src/test/resources/import/) и в eSport (src/test/resources/import/) — меняешь одно,
перегенерируй и скопируй в оба репо: `python3 generate.py`.
"""
import calendar
import json
import math
import os
import struct

OUT = os.path.dirname(os.path.abspath(__file__))
FIT_EPOCH = 631065600
T0 = calendar.timegm((2026, 6, 14, 6, 0, 0))  # 14.06.2026 06:00 UTC

# ---------------------------------------------------------------- FIT writer

CRC_TABLE = [0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
             0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400]


def fit_crc(data, crc=0):
    for byte in data:
        tmp = CRC_TABLE[crc & 0xF]
        crc = (crc >> 4) & 0x0FFF
        crc = crc ^ tmp ^ CRC_TABLE[byte & 0xF]
        tmp = CRC_TABLE[crc & 0xF]
        crc = (crc >> 4) & 0x0FFF
        crc = crc ^ tmp ^ CRC_TABLE[(byte >> 4) & 0xF]
    return crc


# base type: (byte, struct format, size, invalid)
BASE = {
    'enum': (0x00, 'B', 1, 0xFF), 'sint8': (0x01, 'b', 1, 0x7F), 'uint8': (0x02, 'B', 1, 0xFF),
    'sint16': (0x83, 'h', 2, 0x7FFF), 'uint16': (0x84, 'H', 2, 0xFFFF), 'sint32': (0x85, 'i', 4, 0x7FFFFFFF),
    'uint32': (0x86, 'I', 4, 0xFFFFFFFF), 'string': (0x07, None, None, None), 'uint8z': (0x0A, 'B', 1, 0),
    'uint16z': (0x8B, 'H', 2, 0), 'uint32z': (0x8C, 'I', 4, 0),
}


class Fit:
    def __init__(self, header_size=14, protocol=0x20):
        self.data = bytearray()
        self.defs = {}
        self.header_size = header_size
        self.protocol = protocol
        self.marks = {}

    def define(self, local, global_num, fields, big=False, dev=None):
        header = 0x40 | local | (0x20 if dev else 0)
        b = bytearray([header, 0, 1 if big else 0])
        b += struct.pack('>H' if big else '<H', global_num)
        b.append(len(fields))
        spec = []
        for field in fields:
            num, typ = field[0], field[1]
            base, fmt, size, inv = BASE[typ]
            if typ == 'string':
                size = field[2]
            b += bytes([num, size, base])
            spec.append((typ, size))
        dev_size = 0
        if dev:
            b.append(len(dev))
            for num, size, index in dev:
                b += bytes([num, size, index])
                dev_size += size
        self.defs[local] = (big, spec, dev_size)
        self.data += b

    def msg(self, local, values, dev_bytes=b'', compressed=None):
        big, spec, dev_size = self.defs[local]
        b = bytearray([local]) if compressed is None else bytearray([0x80 | (local << 5) | (compressed & 0x1F)])
        assert len(values) == len(spec)
        for (typ, size), v in zip(spec, values):
            base, fmt, _, inv = BASE[typ]
            if typ == 'string':
                enc = (v or '').encode('utf-8')[:size - 1]
                b += enc + bytes(size - len(enc))
            else:
                b += struct.pack(('>' if big else '<') + fmt, inv if v is None else v)
        assert len(dev_bytes) == dev_size
        b += dev_bytes
        self.data += b

    def mark(self, name):
        self.marks[name] = len(self.data)

    def bytes(self):
        header = bytearray([self.header_size, self.protocol]) + struct.pack('<H', 2132) + struct.pack('<I', len(self.data)) + b'.FIT'
        if self.header_size == 14:
            header += struct.pack('<H', fit_crc(header))
        body = bytes(header) + bytes(self.data)
        return body + struct.pack('<H', fit_crc(body))


def fts(t):
    """Секунды от T0 → время FIT."""
    return T0 + t - FIT_EPOCH


def semicircles(deg):
    return int(round(deg * 2147483648.0 / 180.0))


def from_semicircles(s):
    return s * (180.0 / 2147483648.0)


def loop_position(d, center_lat, center_lon, radius=400.0):
    """Точка на петле радиуса radius после d метров пути."""
    angle = d / radius
    lat = center_lat + radius * math.sin(angle) / 111320.0
    lon = center_lon + radius * (1 - math.cos(angle)) / (111320.0 * math.cos(math.radians(center_lat)))
    return lat, lon


# ---------------------------------------------------------------- expected values (правила спеки)

MAX_FILE_BYTES = 20 * 1024 * 1024
MAX_POINTS = 200000
PAUSE_GAP = 30
NOISE = 3.0
MIN_LAPS = 2


def rnd(x):
    return math.floor(x + 0.5)


def valid_pos(p):
    lat, lon = p.get('lat'), p.get('lon')
    if lat is None or lon is None:
        return False
    if lat == 0.0 and lon == 0.0:
        return False
    return -90 <= lat <= 90 and -180 <= lon <= 180


def haversine(a, b):
    lat1, lat2 = math.radians(a[0]), math.radians(b[0])
    dlat = lat2 - lat1
    dlon = math.radians(b[1] - a[1])
    h = math.sin(dlat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(dlon / 2) ** 2
    return 2 * 6371000.0 * math.asin(math.sqrt(min(max(h, 0.0), 1.0)))


def gain(alts):
    if len(alts) < 2:
        return None
    ref, total = alts[0], 0.0
    for a in alts[1:]:
        if a < ref:
            ref = a
        elif a - ref >= NOISE:
            total += a - ref
            ref = a
    return total


def avg(values):
    return None if not values else rnd(sum(values) / len(values))


def expected(fmt, source, sport_type, sport_name, points, start_ms=None, elapsed=None, timer=None,
             distance=None, ascent=None, avg_cad=None, avg_power=None, laps=(), file_size=0):
    pts = sorted(points, key=lambda p: p['t'])
    start = start_ms if start_ms is not None else pts[0]['t']
    pts = [p for p in pts if p['t'] >= start]
    thinned = file_size > MAX_FILE_BYTES or len(pts) > MAX_POINTS
    assert not thinned
    track = [p for p in pts if valid_pos(p)]
    hr = []
    last_second = None
    for p in pts:
        bpm = p.get('hr')
        if bpm is None or not (25 <= bpm <= 240):
            continue
        second = (p['t'] - start) // 1000
        if second == last_second:
            hr[-1] = (p['t'], bpm)
        else:
            hr.append((p['t'], bpm))
        last_second = second
    last = pts[-1]['t'] if pts else None
    el = elapsed if elapsed else ((last - start) / 1000.0 if last is not None else 0.0)
    if timer:
        tm = timer
    else:
        pauses = sum((pts[i]['t'] - pts[i - 1]['t']) / 1000.0 for i in range(1, len(pts))
                     if (pts[i]['t'] - pts[i - 1]['t']) / 1000.0 > PAUSE_GAP)
        tm = max(el - pauses, 0.0)
    dist = distance if distance else None
    if dist is None:
        rec = [p['dist'] for p in pts if p.get('dist') is not None]
        if rec and max(rec) > 0:
            dist = max(rec)
    if dist is None:
        length = sum(haversine((track[i - 1]['lat'], track[i - 1]['lon']), (track[i]['lat'], track[i]['lon']))
                     for i in range(1, len(track)))
        dist = length if length > 0 else None
    asc = ascent if ascent is not None else gain([p['alt'] for p in pts if p.get('alt') is not None])
    cad = avg_cad if avg_cad is not None else avg([p['cad'] for p in pts if p.get('cad') is not None and p['cad'] > 0])
    pw = avg_power if avg_power is not None else avg([p['power'] for p in pts if p.get('power') is not None])

    def enc_track(p):
        return '%d:%d:%d' % (rnd(p['lat'] * 100000.0), rnd(p['lon'] * 100000.0), (p['t'] - start) // 1000)

    lap_list = []
    if len(laps) >= MIN_LAPS:
        laps_sorted = sorted(laps, key=lambda l: l['start'])
        for i, lap in enumerate(laps_sorted):
            end = lap.get('end')
            if end is None and lap.get('timer'):
                end = lap['start'] + int(lap['timer'] * 1000)
            if end is None and i + 1 < len(laps_sorted):
                end = laps_sorted[i + 1]['start']
            if end is None:
                end = last
            ld = lap.get('dist') if lap.get('dist') and lap['dist'] > 0 else None
            lt = lap['timer'] if lap.get('timer') and lap['timer'] > 0 else (end - lap['start']) / 1000.0
            lhr = lap.get('hr') if lap.get('hr') is not None and 25 <= lap['hr'] <= 240 else \
                avg([b for (t, b) in hr if lap['start'] <= t < end])
            lap_list.append({
                'lapIndex': i,
                'startOffsetSeconds': (lap['start'] - start) // 1000,
                'endOffsetSeconds': (max(end, lap['start']) - start) // 1000,
                'distanceMeters': rnd(ld) if ld is not None else None,
                'avgHeartRate': lhr,
                'avgPaceSecPerKm': rnd(lt / (ld / 1000.0)) if ld is not None and lt > 0 else None,
                'isManual': bool(lap.get('manual')),
            })
    return {
        'format': fmt,
        'sourceApp': source,
        'sportType': sport_type,
        'sportName': sport_name,
        'startedAt': start,
        'durationSeconds': rnd(tm),
        'elapsedSeconds': rnd(max(el, tm)),
        'distanceMeters': rnd(dist) if dist is not None else None,
        'elevationGainMeters': rnd(asc) if asc is not None else None,
        'trackPointsCount': len(track),
        'trackFirst': enc_track(track[0]) if track else None,
        'trackLast': enc_track(track[-1]) if track else None,
        'heartRateSamplesCount': len(hr),
        'heartRateFirst': '%d:%d' % ((hr[0][0] - start) // 1000, hr[0][1]) if hr else None,
        'avgHeartRate': avg([b for _, b in hr]),
        'maxHeartRate': max(b for _, b in hr) if hr else None,
        'avgCadence': cad,
        'avgPowerWatts': pw,
        'isThinned': thinned,
        'laps': lap_list,
    }


def ms(t):
    return (T0 + t) * 1000


# ---------------------------------------------------------------- Garmin Forerunner: бег с паузой и кругами

def garmin_run():
    fit = Fit(header_size=14, protocol=0x20)
    fit.define(0, 0, [(0, 'enum'), (1, 'uint16'), (2, 'uint16'), (3, 'uint32z'), (4, 'uint32')])
    fit.msg(0, [4, 1, 3113, 1234567890, fts(0)])
    fit.define(1, 207, [(3, 'uint8')])  # developer_data_id — декодер его пропускает
    fit.msg(1, [0])
    fit.define(2, 206, [(0, 'uint8'), (1, 'uint8'), (2, 'uint8'), (3, 'string', 16), (8, 'string', 8)])
    fit.msg(2, [0, 0, 0x84, 'Stryd Power', 'W'])
    fit.define(8, 23, [(253, 'uint32'), (2, 'uint16'), (4, 'uint16'), (27, 'string', 20)])
    fit.msg(8, [fts(0), 1, 3113, 'Forerunner 255'])
    fit.define(3, 21, [(253, 'uint32'), (0, 'enum'), (1, 'enum')])
    fit.msg(3, [fts(0), 0, 0])  # timer start
    fit.define(4, 20, [(253, 'uint32'), (0, 'sint32'), (1, 'sint32'), (3, 'uint8'), (4, 'uint8'), (5, 'uint32'), (78, 'uint32')],
               dev=[(0, 2, 0)])
    fit.define(5, 19, [(253, 'uint32'), (2, 'uint32'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'), (15, 'uint8'),
                       (24, 'enum'), (25, 'enum'), (254, 'uint16')])
    points = []
    times = list(range(0, 600)) + list(range(660, 1260))
    laps_raw = [
        {'start': 0, 'end': 400, 'timer': 400.0, 'hr': 131, 'trigger': 2},
        {'start': 400, 'end': 900, 'timer': 440.0, 'hr': 137, 'trigger': 0},
        {'start': 900, 'end': 1260, 'timer': 360.0, 'hr': None, 'trigger': 7},
    ]

    def dist_at(t):
        return 3.0 * t if t < 660 else 1800.0 + 3.0 * (t - 660)

    lap_dist = {0: 1200.0, 1: dist_at(900) - 1200.0, 2: dist_at(1259) - dist_at(900)}
    next_lap = 0
    for t in times:
        if t == 660:
            fit.msg(3, [fts(660), 0, 0])
        while next_lap < 2 and t >= laps_raw[next_lap]['end']:
            lap = laps_raw[next_lap]
            fit.msg(5, [fts(lap['end']), fts(lap['start']), (lap['end'] - lap['start']) * 1000, int(lap['timer'] * 1000),
                        int(round(lap_dist[next_lap] * 100)), lap['hr'], lap['trigger'], 1, next_lap])
            next_lap += 1
        d = dist_at(t)
        lat, lon = loop_position(d, 60.01, 30.02)
        s_lat, s_lon = semicircles(lat), semicircles(lon)
        hr = 120 + (t % 60) // 2
        cad = 85 + t % 5
        alt = 100 + 10 * math.sin(2 * math.pi * t / 600)
        alt_raw = int(round((alt + 500) * 5))
        dist_raw = int(round(d * 100))
        fit.msg(4, [fts(t), s_lat, s_lon, hr, cad, dist_raw, alt_raw], dev_bytes=struct.pack('<H', 250 + t % 7))
        if t == 1000:
            fit.mark('after_record_1000')
        points.append({'t': ms(t), 'lat': from_semicircles(s_lat), 'lon': from_semicircles(s_lon), 'hr': hr, 'cad': cad,
                       'dist': dist_raw / 100.0, 'alt': alt_raw / 5.0 - 500.0})
        if t == 599:
            fit.msg(3, [fts(600), 0, 4])  # timer stop_all
    lap = laps_raw[2]
    fit.msg(5, [fts(1260), fts(900), 360000, 360000, int(round(lap_dist[2] * 100)), None, 7, 1, 2])
    total = int(round(dist_at(1259) * 100))
    fit.define(6, 18, [(253, 'uint32'), (2, 'uint32'), (5, 'enum'), (6, 'enum'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'),
                       (16, 'uint8'), (18, 'uint8'), (20, 'uint16'), (22, 'uint16'), (110, 'string', 16), (254, 'uint16')])
    fit.msg(6, [fts(1260), fts(0), 1, 0, 1260000, 1200000, total, 135, 87, None, 25, 'Run', 0])
    fit.define(7, 34, [(253, 'uint32'), (0, 'uint32'), (1, 'uint16'), (2, 'enum')])
    fit.msg(7, [fts(1260), 1200000, 1, 0])
    data = fit.bytes()
    laps = [{'start': ms(l['start']), 'end': ms(l['end']), 'timer': l['timer'], 'dist': round(lap_dist[i] * 100) / 100.0,
             'hr': l['hr'], 'manual': l['trigger'] == 0} for i, l in enumerate(laps_raw)]
    full = expected('FIT', 'garmin', 'RUNNING', 'running', points, start_ms=ms(0), elapsed=1260.0, timer=1200.0,
                    distance=total / 100.0, ascent=25.0, avg_cad=87, laps=laps, file_size=len(data))
    # Часы выключили посреди записи: файл обрезан после точки 1000 + 7 байт следующей — сессии и третьего круга нет.
    cut = fit.header_size + fit.marks['after_record_1000'] + 7
    cut_points = [p for p in points if p['t'] <= ms(1000)]
    truncated = expected('FIT', 'garmin', 'RUNNING', 'running', cut_points, laps=laps[:2], file_size=cut)
    return data, full, cut, truncated


# ---------------------------------------------------------------- Polar Vantage: велосипед, big-endian, заголовок 12

def polar_ride():
    fit = Fit(header_size=12, protocol=0x10)
    fit.define(0, 0, [(0, 'enum'), (1, 'uint16'), (2, 'uint16'), (4, 'uint32')], big=True)
    fit.msg(0, [4, 123, 230, fts(0)])
    # Тот же локальный номер 0 переопределяется под record — так делают многие часы.
    fit.define(0, 20, [(253, 'uint32'), (0, 'sint32'), (1, 'sint32'), (2, 'uint16'), (3, 'uint8'), (4, 'uint8'),
                       (5, 'uint32'), (7, 'uint16')], big=True)
    fit.define(1, 19, [(253, 'uint32'), (2, 'uint32'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'), (15, 'uint8'),
                       (24, 'enum'), (25, 'enum')], big=True)
    points = []
    lap_dist = [7200.0, 8.0 * 1799 - 7200.0]
    for t in range(0, 1800):
        if t == 900:
            fit.msg(1, [fts(900), fts(0), 900000, 900000, int(lap_dist[0] * 100), 141, 2, 2])
        d = 8.0 * t
        lat, lon = loop_position(d, 59.91, 30.11, radius=1500.0)
        s_lat, s_lon = semicircles(lat), semicircles(lon)
        alt = 40 + (25 * t / 900 if t < 900 else 25 - 0.5 * math.sin(t / 7.0))
        alt_raw = int(round((alt + 500) * 5))
        hr = 130 + (t % 40) // 4
        cad = 88 + t % 3
        power = 180 + t % 20
        dist_raw = int(round(d * 100))
        fit.msg(0, [fts(t), s_lat, s_lon, alt_raw, hr, cad, dist_raw, power])
        points.append({'t': ms(t), 'lat': from_semicircles(s_lat), 'lon': from_semicircles(s_lon), 'alt': alt_raw / 5.0 - 500.0,
                       'hr': hr, 'cad': cad, 'dist': dist_raw / 100.0, 'power': power})
    fit.msg(1, [fts(1800), fts(900), 900000, 900000, int(round(lap_dist[1] * 100)), 142, 2, 2])
    total = int(round(8.0 * 1799 * 100))
    fit.define(2, 18, [(253, 'uint32'), (2, 'uint32'), (5, 'enum'), (6, 'enum'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'),
                       (18, 'uint8')], big=True)
    fit.msg(2, [fts(1800), fts(0), 2, 7, 1800000, 1800000, total, 89])
    data = fit.bytes()
    laps = [{'start': ms(0), 'end': ms(900), 'timer': 900.0, 'dist': lap_dist[0], 'hr': 141, 'manual': False},
            {'start': ms(900), 'end': ms(1800), 'timer': 900.0, 'dist': round(lap_dist[1] * 100) / 100.0, 'hr': 142, 'manual': False}]
    exp = expected('FIT', 'polar', 'CYCLING', 'cycling', points, start_ms=ms(0), elapsed=1800.0, timer=1800.0,
                   distance=total / 100.0, avg_cad=89, laps=laps, file_size=len(data))
    return data, exp


# ---------------------------------------------------------------- Suunto: ориентирование по имени профиля

def suunto_orienteering():
    fit = Fit(header_size=14, protocol=0x20)
    fit.define(0, 0, [(0, 'enum'), (1, 'uint16'), (2, 'uint16'), (4, 'uint32')])
    fit.msg(0, [4, 23, 47, fts(0)])
    fit.define(1, 20, [(253, 'uint32'), (0, 'sint32'), (1, 'sint32'), (2, 'uint16'), (3, 'uint8'), (4, 'uint8'), (5, 'uint32')])
    fit.define(2, 19, [(253, 'uint32'), (2, 'uint32'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'), (15, 'uint8'), (24, 'enum')])
    points = []
    laps = []
    for t in range(0, 2700):
        if t > 0 and t % 540 == 0:
            k = t // 540 - 1
            fit.msg(2, [fts(t), fts(k * 540), 540000, 540000, int(round(2.5 * 540 * 100)), None, 0])
            laps.append({'start': ms(k * 540), 'end': ms(t), 'timer': 540.0, 'dist': 1350.0, 'hr': None, 'manual': True})
        d = 2.5 * t
        lat, lon = loop_position(d, 61.35, 29.95, radius=300.0)
        gps = not (100 <= t <= 104)
        s_lat = semicircles(lat) if gps else None
        s_lon = semicircles(lon) if gps else None
        alt = 80 + 15 * math.sin(2 * math.pi * t / 900) + (t % 4) * 0.4
        alt_raw = int(round((alt + 500) * 5))
        hr = None if t < 60 else 140 + (t % 30) // 3
        cad = 82 + t % 4
        dist_raw = int(round(d * 100))
        fit.msg(1, [fts(t), s_lat, s_lon, alt_raw, hr, cad, dist_raw])
        p = {'t': ms(t), 'alt': alt_raw / 5.0 - 500.0, 'hr': hr, 'cad': cad, 'dist': dist_raw / 100.0}
        if gps:
            p['lat'], p['lon'] = from_semicircles(s_lat), from_semicircles(s_lon)
        points.append(p)
    fit.msg(2, [fts(2700), fts(2160), 540000, 540000, int(round((2.5 * 2699 - 2160 * 2.5) * 100)), None, 0])
    laps.append({'start': ms(2160), 'end': ms(2700), 'timer': 540.0, 'dist': round((2.5 * 2699 - 2160 * 2.5) * 100) / 100.0,
                 'hr': None, 'manual': True})
    fit.define(3, 18, [(253, 'uint32'), (2, 'uint32'), (5, 'enum'), (6, 'enum'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'),
                       (22, 'uint16'), (110, 'string', 16)])
    total = int(round(2.5 * 2699 * 100))
    fit.msg(3, [fts(2700), fts(0), 1, 0, 2700000, 2700000, total, 41, 'Orienteering'])
    data = fit.bytes()
    exp = expected('FIT', 'suunto', 'ORIENTEERING', 'running', points, start_ms=ms(0), elapsed=2700.0, timer=2700.0,
                   distance=total / 100.0, ascent=41.0, laps=laps, file_size=len(data))
    return data, exp


# ---------------------------------------------------------------- Coros: триатлон, сжатые метки времени

def coros_triathlon():
    fit = Fit(header_size=14, protocol=0x20)
    fit.define(0, 0, [(0, 'enum'), (1, 'uint16'), (2, 'uint16'), (4, 'uint32')])
    fit.msg(0, [4, 294, 841, fts(0)])
    fit.define(2, 21, [(253, 'uint32'), (0, 'enum'), (1, 'enum')])
    fit.msg(2, [fts(0), 0, 0])
    # record без поля времени: время — в сжатом заголовке (локальный номер 1).
    fit.define(1, 20, [(0, 'sint32'), (1, 'sint32'), (3, 'uint8'), (4, 'uint8'), (5, 'uint32')])
    fit.define(3, 19, [(253, 'uint32'), (2, 'uint32'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32'), (25, 'enum')])
    fit.define(4, 18, [(253, 'uint32'), (2, 'uint32'), (5, 'enum'), (6, 'enum'), (7, 'uint32'), (8, 'uint32'), (9, 'uint32')])
    legs = [  # (start, end, sport, sub_sport, speed, has_cadence)
        (0, 900, 5, 18, 1.2, False),
        (900, 960, 3, 0, 1.0, False),
        (960, 2760, 2, 7, 9.0, True),
        (2760, 2820, 3, 0, 1.0, False),
        (2820, 4020, 1, 0, 3.2, True),
    ]
    points_by_leg = [[] for _ in legs]
    for index, (start, end, sport, sub, speed, has_cad) in enumerate(legs):
        for t in range(start, end):
            d = speed * (t - start)
            lat, lon = loop_position(d + index * 37.0, 55.10, 37.20, radius=600.0)
            s_lat, s_lon = semicircles(lat), semicircles(lon)
            hr = 125 + index * 6 + (t % 20) // 5
            cad = (84 + t % 6) if has_cad else None
            dist_raw = int(round(d * 100))
            fit.msg(1, [s_lat, s_lon, hr, cad, dist_raw], compressed=fts(t))
            points_by_leg[index].append({'t': ms(t), 'lat': from_semicircles(s_lat), 'lon': from_semicircles(s_lon), 'hr': hr,
                                         'cad': cad, 'dist': dist_raw / 100.0})
        total = int(round(speed * (end - start) * 100))
        fit.msg(3, [fts(end), fts(start), (end - start) * 1000, (end - start) * 1000, total, sport])
        fit.msg(4, [fts(end), fts(start), sport, sub, (end - start) * 1000, (end - start) * 1000, total])
    data = fit.bytes()
    names = {5: ('swimming', None), 2: ('cycling', 'CYCLING'), 1: ('running', 'RUNNING')}
    workouts = []
    for index, (start, end, sport, sub, speed, has_cad) in enumerate(legs):
        if sport == 3:
            continue
        name, sport_type = names[sport]
        total = int(round(speed * (end - start) * 100))
        workouts.append(expected('FIT', 'coros', sport_type, name, points_by_leg[index], start_ms=ms(start),
                                 elapsed=float(end - start), timer=float(end - start), distance=total / 100.0,
                                 laps=[{'start': ms(start)}], file_size=len(data)))
    return data, workouts


# ---------------------------------------------------------------- Garmin: силовая без GPS

def garmin_strength():
    fit = Fit(header_size=14, protocol=0x20)
    fit.define(0, 0, [(0, 'enum'), (1, 'uint16'), (2, 'uint16'), (4, 'uint32')])
    fit.msg(0, [4, 1, 3290, fts(0)])
    fit.define(1, 20, [(253, 'uint32'), (3, 'uint8')])
    points = []
    for t in range(0, 1500):
        hr = 95 + (t % 120) // 3
        fit.msg(1, [fts(t), hr])
        points.append({'t': ms(t), 'hr': hr})
    fit.define(2, 18, [(253, 'uint32'), (2, 'uint32'), (5, 'enum'), (6, 'enum'), (7, 'uint32'), (8, 'uint32')])
    fit.msg(2, [fts(1500), fts(0), 10, 20, 1500000, 1400000])
    data = fit.bytes()
    exp = expected('FIT', 'garmin', 'STRENGTH', 'strength_training', points, start_ms=ms(0), elapsed=1500.0, timer=1400.0,
                   file_size=len(data))
    return data, exp


# ---------------------------------------------------------------- Strava GPX

def iso(t):
    import time
    return time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(T0 + t))


def strava_gpx():
    times = list(range(0, 900)) + list(range(990, 1800))
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<gpx creator="StravaGPX Android" version="1.1" xmlns="http://www.topografix.com/GPX/1/1" '
             'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" '
             'xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">',
             ' <metadata>', '  <time>%s</time>' % iso(0), ' </metadata>',
             ' <trk>', '  <name>Утренний бег</name>', '  <type>running</type>', '  <trkseg>']
    points = []
    for t in times:
        d = 3.1 * (t if t < 990 else t - 90)
        lat, lon = loop_position(d, 56.33, 43.99, radius=500.0)
        lat_s, lon_s = '%.7f' % lat, '%.7f' % lon
        ele_s = '%.1f' % (120 + 6 * math.sin(t / 40.0) + 0.2 * (t % 3))
        hr = None if t < 10 else 128 + (t % 45) // 3
        cad = 84 + t % 5
        ext = '<extensions><gpxtpx:TrackPointExtension>%s<gpxtpx:cad>%d</gpxtpx:cad></gpxtpx:TrackPointExtension></extensions>' % (
            '<gpxtpx:hr>%d</gpxtpx:hr>' % hr if hr is not None else '', cad)
        lines.append('   <trkpt lat="%s" lon="%s">' % (lat_s, lon_s))
        lines.append('    <ele>%s</ele>' % ele_s)
        lines.append('    <time>%s</time>' % iso(t))
        lines.append('    ' + ext)
        lines.append('   </trkpt>')
        points.append({'t': ms(t), 'lat': float(lat_s), 'lon': float(lon_s), 'alt': float(ele_s), 'hr': hr, 'cad': cad})
    lines += ['  </trkseg>', ' </trk>', '</gpx>', '']
    data = '\n'.join(lines).encode('utf-8')
    exp = expected('GPX', 'strava', 'RUNNING', 'running', points, file_size=len(data))
    return data, exp


def route_gpx():
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<gpx creator="Garmin Connect" version="1.1" xmlns="http://www.topografix.com/GPX/1/1">',
             ' <rte>', '  <name>Маршрут</name>']
    for i in range(20):
        lat, lon = loop_position(i * 50.0, 58.0, 33.0)
        lines.append('  <rtept lat="%.7f" lon="%.7f"><ele>%.1f</ele></rtept>' % (lat, lon, 50 + i))
    lines += [' </rte>', ' <trk><trkseg>']
    for i in range(20):
        lat, lon = loop_position(i * 50.0, 58.0, 33.0)
        lines.append('  <trkpt lat="%.7f" lon="%.7f"><ele>%.1f</ele></trkpt>' % (lat, lon, 50 + i))
    lines += [' </trkseg></trk>', '</gpx>', '']
    return '\n'.join(lines).encode('utf-8')


# ---------------------------------------------------------------- Polar Flow TCX

def polar_tcx():
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" '
             'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" '
             'xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2">',
             ' <Activities>', '  <Activity Sport="Running">', '   <Id>%s</Id>' % iso(0)]
    points = []
    laps_spec = [(0, 600, 1800.0, 145, 'Manual'), (600, 1200, 1850.0, None, 'Distance')]
    laps = []
    for start, end, dist, hr_avg, trigger in laps_spec:
        lines.append('   <Lap StartTime="%s">' % iso(start))
        lines.append('    <TotalTimeSeconds>%.1f</TotalTimeSeconds>' % (end - start))
        lines.append('    <DistanceMeters>%.1f</DistanceMeters>' % dist)
        if hr_avg is not None:
            lines.append('    <AverageHeartRateBpm><Value>%d</Value></AverageHeartRateBpm>' % hr_avg)
        lines.append('    <MaximumHeartRateBpm><Value>171</Value></MaximumHeartRateBpm>')
        lines.append('    <Intensity>Active</Intensity>')
        lines.append('    <TriggerMethod>%s</TriggerMethod>' % trigger)
        lines.append('    <Track>')
        last = None
        for t in range(start, end, 2):
            d = 3.0 * t + (50.0 if t >= 600 else 0.0) * (t - 600) / 600.0
            lat, lon = loop_position(d, 60.05, 30.40, radius=350.0)
            lat_s, lon_s = '%.8f' % lat, '%.8f' % lon
            alt_s = '%.1f' % (30 + 4 * math.sin(t / 60.0))
            dist_s = '%.1f' % d
            hr = 136 + (t % 50) // 5
            cad = 86 + t % 3
            lines.append('     <Trackpoint>')
            lines.append('      <Time>%s</Time>' % iso(t))
            lines.append('      <Position><LatitudeDegrees>%s</LatitudeDegrees><LongitudeDegrees>%s</LongitudeDegrees></Position>' % (lat_s, lon_s))
            lines.append('      <AltitudeMeters>%s</AltitudeMeters>' % alt_s)
            lines.append('      <DistanceMeters>%s</DistanceMeters>' % dist_s)
            lines.append('      <HeartRateBpm><Value>%d</Value></HeartRateBpm>' % hr)
            lines.append('      <Extensions><ns3:TPX><ns3:RunCadence>%d</ns3:RunCadence></ns3:TPX></Extensions>' % cad)
            lines.append('     </Trackpoint>')
            points.append({'t': ms(t), 'lat': float(lat_s), 'lon': float(lon_s), 'alt': float(alt_s), 'dist': float(dist_s),
                           'hr': hr, 'cad': cad})
            last = t
        lines.append('    </Track>')
        lines.append('   </Lap>')
        laps.append({'start': ms(start), 'end': ms(last), 'timer': float(end - start), 'dist': dist, 'hr': hr_avg,
                     'manual': trigger == 'Manual'})
    lines += ['   <Creator xsi:type="Device_t"><Name>Polar Vantage V2</Name></Creator>',
              '  </Activity>', ' </Activities>',
              ' <Author xsi:type="Application_t"><Name>Polar Flow</Name></Author>',
              '</TrainingCenterDatabase>', '']
    data = '\n'.join(lines).encode('utf-8')
    exp = expected('TCX', 'polar', 'RUNNING', 'running', points, start_ms=ms(0), elapsed=(points[-1]['t'] - ms(0)) / 1000.0,
                   timer=1200.0, distance=3650.0, laps=laps, file_size=len(data))
    return data, exp


# ---------------------------------------------------------------- main

def write(name, data):
    with open(os.path.join(OUT, name), 'wb') as f:
        f.write(data)


def main():
    cases = []
    run, run_exp, cut, cut_exp = garmin_run()
    write('garmin-forerunner-run.fit', run)
    cases.append({'name': 'Garmin: бег с паузой, полями разработчика и тремя кругами', 'file': 'garmin-forerunner-run.fit',
                  'expected': {'format': 'FIT', 'workouts': [run_exp]}})
    cases.append({'name': 'Garmin: файл обрезан до записи сессии', 'file': 'garmin-forerunner-run.fit', 'truncateTo': cut,
                  'expected': {'format': 'FIT', 'workouts': [cut_exp]}})
    ride, ride_exp = polar_ride()
    write('polar-vantage-ride.fit', ride)
    cases.append({'name': 'Polar: велосипед, big-endian, заголовок 12 байт', 'file': 'polar-vantage-ride.fit',
                  'expected': {'format': 'FIT', 'workouts': [ride_exp]}})
    o, o_exp = suunto_orienteering()
    write('suunto-orienteering.fit', o)
    cases.append({'name': 'Suunto: ориентирование по профилю спорта, точки без GPS', 'file': 'suunto-orienteering.fit',
                  'expected': {'format': 'FIT', 'workouts': [o_exp]}})
    tri, tri_exp = coros_triathlon()
    write('coros-triathlon.fit', tri)
    cases.append({'name': 'Coros: триатлон — три тренировки, переходы пропущены', 'file': 'coros-triathlon.fit',
                  'expected': {'format': 'FIT', 'workouts': tri_exp}})
    st, st_exp = garmin_strength()
    write('garmin-strength.fit', st)
    cases.append({'name': 'Garmin: силовая без трека', 'file': 'garmin-strength.fit',
                  'expected': {'format': 'FIT', 'workouts': [st_exp]}})
    gpx, gpx_exp = strava_gpx()
    write('strava-run.gpx', gpx)
    cases.append({'name': 'Strava GPX: пульс, каденс, пауза разрывом', 'file': 'strava-run.gpx',
                  'expected': {'format': 'GPX', 'workouts': [gpx_exp]}})
    tcx, tcx_exp = polar_tcx()
    write('polar-flow-run.tcx', tcx)
    cases.append({'name': 'Polar Flow TCX: два круга', 'file': 'polar-flow-run.tcx',
                  'expected': {'format': 'TCX', 'workouts': [tcx_exp]}})
    write('garmin-route.gpx', route_gpx())
    cases.append({'name': 'GPX-маршрут без времени', 'file': 'garmin-route.gpx', 'expected': {'failure': 'NO_TIME'}})
    with open(os.path.join(OUT, 'expectations.json'), 'w', encoding='utf-8') as f:
        json.dump({'cases': cases}, f, ensure_ascii=False, indent=1)
        f.write('\n')


if __name__ == '__main__':
    main()
