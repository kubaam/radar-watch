"""Render the Czech and English voice prompts bundled in the app (22.05 kHz mono 16-bit PCM, no header).

The app ships its own prompts because phones without Google services often have no TTS engine.
Usage: python make_voice.py cs <cs_CZ-jirka-medium.onnx> <res/raw dir> [prompt ...]
       python make_voice.py en <en_US-ljspeech-medium.onnx> <res/raw-en dir> [prompt ...]
Needs: pip install piper-tts
"""

import sys
from pathlib import Path

import numpy as np
from piper_tts import PiperVoice

SAMPLE_RATE = 22050
SILENCE = 400  # amplitude out of 32767
PADDING = SAMPLE_RATE // 20

CZECH: dict[str, str] = {
    "v_radar": "Pozor, radar.",
    "v_signal": "Pozor, kamera na semaforu.",
    "v_section": "Pozor, úsekové měření.",
    "v_zone": "Pozor, měřený úsek.",
    "v_reported": "Pozor, nahlášený radar.",
    "v_patrol": "Pozor, policejní hlídka.",
    "v_section_start": "Začátek úsekového měření.",
    "v_section_end": "Konec úsekového měření.",
    "v_average_high": "Snižte průměrnou rychlost.",
    "v_slow_down": "Zpomalte.",
    "v_sign": "Cedule měření rychlosti.",
    "v_radio": "V dosahu je měřicí technika.",
    "v_saved": "Radar uložen.",
    "v_gps_lost": "Ztracen signál GPS.",
    "v_d1000": "Za jeden kilometr.",
    "v_d700": "Za sedm set metrů.",
    "v_d500": "Za pět set metrů.",
    "v_d300": "Za tři sta metrů.",
    "v_d200": "Za dvě stě metrů.",
    "v_d100": "Za sto metrů.",
    "v_l20": "Limit dvacet.",
    "v_l30": "Limit třicet.",
    "v_l40": "Limit čtyřicet.",
    "v_l50": "Limit padesát.",
    "v_l60": "Limit šedesát.",
    "v_l70": "Limit sedmdesát.",
    "v_l80": "Limit osmdesát.",
    "v_l90": "Limit devadesát.",
    "v_l100": "Limit sto.",
    "v_l110": "Limit sto deset.",
    "v_l120": "Limit sto dvacet.",
    "v_l130": "Limit sto třicet.",
}

ENGLISH: dict[str, str] = {
    "v_radar": "Speed camera.",
    "v_signal": "Red light camera.",
    "v_section": "Average speed section.",
    "v_zone": "Speed check zone.",
    "v_reported": "Reported speed camera.",
    "v_patrol": "Police patrol.",
    "v_section_start": "Average speed section starts.",
    "v_section_end": "Average speed section ends.",
    "v_average_high": "Lower your average speed.",
    "v_slow_down": "Slow down.",
    "v_sign": "Speed check sign.",
    "v_radio": "Speed check equipment in range.",
    "v_saved": "Camera saved.",
    "v_gps_lost": "GPS signal lost.",
    "v_d1000": "In one kilometer.",
    "v_d700": "In seven hundred meters.",
    "v_d500": "In five hundred meters.",
    "v_d300": "In three hundred meters.",
    "v_d200": "In two hundred meters.",
    "v_d100": "In one hundred meters.",
    "v_l20": "Limit twenty.",
    "v_l30": "Limit thirty.",
    "v_l40": "Limit forty.",
    "v_l50": "Limit fifty.",
    "v_l60": "Limit sixty.",
    "v_l70": "Limit seventy.",
    "v_l80": "Limit eighty.",
    "v_l90": "Limit ninety.",
    "v_l100": "Limit one hundred.",
    "v_l110": "Limit one hundred ten.",
    "v_l120": "Limit one hundred twenty.",
    "v_l130": "Limit one hundred thirty.",
}


def trim(pcm: bytes) -> bytes:
    """Cut the silence around the words: every tenth of a second counts in a warning."""
    samples = np.frombuffer(pcm, dtype=np.int16)
    loud = np.flatnonzero(np.abs(samples.astype(np.int32)) > SILENCE)
    return samples[max(loud[0] - PADDING, 0) : loud[-1] + PADDING].tobytes()


def main() -> None:
    prompts = {"cs": CZECH, "en": ENGLISH}[sys.argv[1]]
    voice = PiperVoice.load(sys.argv[2])
    out = Path(sys.argv[3])
    out.mkdir(parents=True, exist_ok=True)
    for name, text in prompts.items():
        if sys.argv[4:] and name not in sys.argv[4:]:
            continue
        pcm = bytearray()
        for chunk in voice.synthesize(text):
            if chunk.sample_rate != SAMPLE_RATE:
                raise ValueError(f"{name}: unexpected sample rate {chunk.sample_rate}")
            pcm += chunk.audio_int16_bytes
        words = trim(bytes(pcm))
        (out / f"{name}.pcm").write_bytes(words)
        print(f"{name}: {len(words) / 2 / SAMPLE_RATE:.2f} s")


if __name__ == "__main__":
    main()
