"""Render the ten NexaPlay scores and generate the matching Minecraft catalog."""
import argparse
import json
import math
import shutil
import subprocess
import tempfile
import wave
from array import array
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

RATE = 24000
TAU = math.tau
ROOT = Path(__file__).resolve().parent
MAJOR = (0, 2, 4, 5, 7, 9, 11)
MINOR = (0, 2, 3, 5, 7, 8, 10)
DORIAN = (0, 2, 3, 5, 7, 9, 10)
PENTATONIC = (0, 2, 4, 7, 9)

# Each composition supplies its own meter, melody, harmony, timbre, and register.
# Melody tokens place scale degrees on an eighth-note grid. None is a rest.
SONGS = [
    ("first_snow", "Первый снег", 78, 4, 62, MAJOR, 0, 4, (0, 4, 5, 3),
     (2, None, 4, 5, None, 4, 2, None, 1, None, 2, None, 4, None, 0, None)),
    ("clocktower_glow", "Свет часовой башни", 88, 3, 60, MAJOR, 1, 0, (0, 3, 1, 4),
     (4, None, 3, 2, None, 0, 1, 2, None, 4, None, 6)),
    ("dunes_at_dusk", "Сумерки над дюнами", 74, 4, 57, MINOR, 5, 2, (0, 5, 6, 3),
     (0, 1, 2, None, None, 4, 2, 1, None, 0, None, 6, 4, None, 2, None)),
    ("frost_lanterns", "Морозные фонари", 102, 4, 64, PENTATONIC, 4, 3, (0, 3, 4, 1),
     (0, None, 2, 4, 3, None, 2, 1, None, 1, 3, 4, None, 3, 5, None)),
    ("north_wall", "Северная стена", 68, 4, 55, DORIAN, 3, 5, (0, 2, 6, 0),
     (0, None, None, 4, None, 3, None, 1, 2, None, 5, None, 4, None, None, 2)),
    ("winter_market", "Зимний базар", 112, 3, 65, MAJOR, 0, 1, (0, 5, 1, 4),
     (2, 1, 0, 2, None, 4, 3, 4, 6, None, 5, 4)),
    ("quiet_oasis", "Тихий оазис", 71, 4, 60, DORIAN, 5, 4, (0, 3, 2, 1),
     (0, None, 2, None, 6, 5, None, 4, None, 2, 3, None, 1, None, 0, None)),
    ("ice_arcade", "Ледяная галерея", 119, 4, 58, MINOR, 3, 0, (0, 3, 4, 6),
     (0, 2, 4, 6, None, 5, 4, 2, 3, None, 6, 4, 3, 2, None, 1)),
    ("last_caravan", "Последний караван", 93, 4, 59, MINOR, 5, 0, (0, 6, 5, 4),
     (4, 2, None, 3, None, 4, 6, None, 5, 4, None, 2, 1, None, 3, 2)),
    ("midnight_sky", "Полночное небо", 80, 3, 63, MAJOR, 1, 4, (0, 2, 3, 4),
     (0, 2, 4, None, 6, 5, 4, None, 7, 6, 4, None)),
]


def compose(song):
    track_id, title, tempo, meter, root, scale, lead, accent, progression, phrase = song

    def midi(degree):
        octaves, index = divmod(degree, len(scale))
        return root + scale[index] + 12 * octaves

    eighth = 600 / tempo
    bar_size = meter * 2
    bars = 20
    notes = []

    def emit(step, instrument, pitch, volume):
        notes.append((round(step * eighth), instrument, pitch, volume))

    for bar in range(bars):
        start = bar * bar_size
        chord = progression[bar % len(progression)] if bar != bars - 1 else 0
        section = bar // 4
        emit(start, 2, midi(chord) - 24, 53)
        if bar % 2 == 1 or section >= 2:
            emit(start + meter, 2, midi(chord + 4) - 24, 37)
        for step in range(0, bar_size, 2 if section < 2 else 1):
            tone = (0, 2, 4, 2)[(step + section + bar) % 4]
            emit(start + step, accent, midi(chord + tone) - 12, 33 if step == 0 else 24)
        if bar == bars - 1:
            for degree in (0, 2, 4, len(scale)):
                emit(start + 1, lead, midi(degree), 40)
            continue
        for step in range(bar_size):
            degree = phrase[((bar % 2) * bar_size + step) % len(phrase)]
            if degree is None or (section == 0 and bar < 2 and step % 2):
                continue
            if section == 2:
                degree = 4 - degree + (1 if bar % 2 == 0 else 0)
            if section == 3 and step % 2 == 0:
                degree += 2
            if section == 4 and step == bar_size - 2:
                degree = chord % len(scale)
            emit(start + step, lead, midi(degree), 61 if step == 0 else 48 + (bar + step) % 8)
    return track_id, title, round(bars * bar_size * eighth) + 28, sorted(notes)


# Inharmonic bell partials, wooden mallets, bass and soft winds.
TIMBRES = (
    (.62, .007, ((1, 1.0, 4.5), (2, .32, 8), (3, .12, 11), (4.01, .06, 16))),
    (1.36, .004, ((1, 1.0, 2.2), (2.01, .27, 4), (2.74, .19, 6), (4.09, .11, 10))),
    (.81, .016, ((1, 1.0, 3.6), (2, .23, 6), (3, .07, 12))),
    (.48, .009, ((1, 1.0, 5.4), (3, .19, 9), (5, .1, 13), (7, .035, 16))),
    (1.05, .005, ((1, 1.0, 3.2), (1.99, .22, 4.7), (3.98, .15, 8.2), (6.01, .06, 10))),
    (.77, .045, ((1, 1.0, 2.3), (2, .15, 5), (3, .1, 6.8))),
)


def render(track, path):
    _, _, ticks, notes = track
    total = math.ceil(ticks * RATE / 20)
    mix = array("f", [0.0]) * total
    cache = {}
    for tick, instrument, pitch, volume in notes:
        key = instrument, pitch
        if key not in cache:
            length, attack, partials = TIMBRES[instrument]
            hz = 440 * 2 ** ((pitch - 69) / 12)
            signal = array("f")
            for i in range(round(length * RATE)):
                t = i / RATE
                envelope = min(1, t / attack, (length - t) / .08)
                signal.append(envelope * sum(
                    a * math.sin(TAU * hz * ratio * t) * math.exp(-decay * t)
                    for ratio, a, decay in partials))
            cache[key] = signal
        offset = round(tick * RATE / 20)
        gain = volume / 100
        for index, value in enumerate(cache[key]):
            target = offset + index
            if target >= total:
                break
            mix[target] += gain * value
            echo = target + 3180
            if echo < total:
                mix[echo] += gain * value * .12
    normalization = .82 / max(.65, max(abs(sample) for sample in mix))
    pcm = array("h", (int(sample * normalization * 32767) for sample in mix))
    with wave.open(str(path), "wb") as out:
        out.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        out.writeframes(pcm.tobytes())


def build(output, ffmpeg):
    output.mkdir(exist_ok=True, parents=True)
    tracks = [compose(song) for song in SONGS]
    catalog = ROOT / "src/main/resources/tracks.tsv"
    catalog.write_text("".join(
        f"{key}\t{title}\t{ticks}\t" + ";".join(",".join(map(str, note)) for note in notes) + "\n"
        for key, title, ticks, notes in tracks
    ), encoding="utf-8")
    sounds = {}
    rendered = []
    with tempfile.TemporaryDirectory(prefix="nexa-score-") as temp:
        raw = Path(temp) / "render.wav"
        for track in tracks:
            key, title, *_ = track
            filename = output / f"{key}.ogg"
            render(track, raw)
            subprocess.run([ffmpeg, "-nostdin", "-loglevel", "error", "-y", "-i", str(raw),
                            "-c:a", "libvorbis", "-q:a", "5", "-metadata", f"title={title}",
                            str(filename)], check=True)
            rendered.append(filename)
            sounds[f"music.{key}"] = {"sounds": [{"name": f"nexaplay:music/{key}", "stream": True}]}
        with ZipFile(output / "NexaPlay-Music-1.21.4.zip", "w", ZIP_DEFLATED) as pack:
            pack.writestr("pack.mcmeta", json.dumps({"pack": {
                "pack_format": 46, "supported_formats": [22, 46], "description": "NexaPlay Background Music"}}))
            pack.writestr("assets/nexaplay/sounds.json", json.dumps(sounds))
            for path in rendered:
                pack.write(path, f"assets/nexaplay/sounds/music/{path.name}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("--output", type=Path, default=ROOT / "tracks")
    cli.add_argument("--ffmpeg", default=shutil.which("ffmpeg") or "ffmpeg")
    options = cli.parse_args()
    build(options.output, options.ffmpeg)
