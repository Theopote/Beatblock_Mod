"""
Contract & boundary-condition tests for BeatBlock's analyze.py audio analyzer.

Runnable with either:
    python -m unittest discover -s src/test/python -v
    pytest src/test/python
"""

import importlib.util
import io
import json
import math
import os
import struct
import sys
import tempfile
import types
import unittest
import wave
from contextlib import redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[3]
ANALYZE_PATH = REPO_ROOT / "src" / "main" / "resources" / "beatblock" / "analyzer" / "analyze.py"


def _load_analyze_module():
    spec = importlib.util.spec_from_file_location("beatblock_analyze", ANALYZE_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _write_pcm16_wav(path: Path, samples, sample_rate: int = 44100):
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        frames = bytearray()
        for s in samples:
            clamped = max(-1.0, min(1.0, float(s)))
            frames.extend(struct.pack("<h", int(round(clamped * 32767.0))))
        wf.writeframes(bytes(frames))


def _make_stub_librosa(np_mod):
    """Lightweight deterministic librosa stub backed by stdlib wave + numpy."""
    librosa_stub = types.SimpleNamespace()

    def load(path, sr=None, mono=True):
        with wave.open(str(path), "rb") as wf:
            file_sr = wf.getframerate()
            n_frames = wf.getnframes()
            raw = wf.readframes(n_frames)
            if len(raw) == 0:
                return np_mod.asarray([], dtype=np_mod.float32), file_sr
            samples = np_mod.frombuffer(raw, dtype="<i2").astype(np_mod.float32) / 32768.0
            return samples, file_sr

    def frames_to_time(frames, sr=22050, hop_length=512):
        arr = np_mod.asarray(frames, dtype=np_mod.float64)
        return arr * (hop_length / float(sr))

    def time_to_frames(t, sr=22050, hop_length=512):
        return int(round(float(t) * float(sr) / float(hop_length)))

    def fft_frequencies(sr=22050, n_fft=2048):
        return np_mod.linspace(0.0, sr / 2.0, n_fft // 2 + 1)

    def stft(y, n_fft=2048, hop_length=512):
        bins = n_fft // 2 + 1
        cols = max(1, len(y) // max(1, hop_length))
        spec = np_mod.ones((bins, cols), dtype=np_mod.float32)
        spec[: bins // 4, :] = 4.0
        return spec

    def beat_track(y=None, sr=22050, units="frames"):
        if len(y) < sr // 2:
            return np_mod.asarray([128.0]), np_mod.asarray([], dtype=np_mod.int64)
        step_frames = max(1, int(round(0.5 * sr / 512.0)))
        total_frames = max(1, len(y) // 512)
        return np_mod.asarray([120.0]), np_mod.arange(0, total_frames, step_frames, dtype=np_mod.int64)

    def tempo(y=None, sr=22050, aggregate=None):
        return np_mod.asarray([120.0, 120.0, 120.0])

    def hpss(y, margin=3.0):
        return y, y

    def onset_detect(y=None, sr=22050, units="frames", backtrack=True, delta=0.05, wait=1):
        peak_frames = []
        hop = 512
        for idx in range(0, len(y), hop):
            seg = y[idx: idx + hop]
            if len(seg) > 0 and float(np_mod.max(np_mod.abs(seg))) > 0.25:
                peak_frames.append(idx // hop)
        return np_mod.asarray(peak_frames, dtype=np_mod.int64)

    def rms(y=None, hop_length=512):
        cols = max(1, (len(y) + hop_length - 1) // hop_length)
        vals = np_mod.zeros(cols, dtype=np_mod.float32)
        for i in range(cols):
            seg = y[i * hop_length: (i + 1) * hop_length]
            if len(seg) > 0:
                vals[i] = float(np_mod.sqrt(np_mod.mean(seg ** 2)))
        return vals.reshape(1, -1)

    def spectral_flatness(y=None, n_fft=2048):
        return np_mod.asarray([[0.15, 0.18, 0.16]], dtype=np_mod.float32)

    librosa_stub.load = load
    librosa_stub.frames_to_time = frames_to_time
    librosa_stub.time_to_frames = time_to_frames
    librosa_stub.fft_frequencies = fft_frequencies
    librosa_stub.stft = stft
    librosa_stub.beat = types.SimpleNamespace(beat_track=beat_track, tempo=tempo)
    librosa_stub.effects = types.SimpleNamespace(hpss=hpss)
    librosa_stub.onset = types.SimpleNamespace(onset_detect=onset_detect)
    librosa_stub.feature = types.SimpleNamespace(rms=rms, spectral_flatness=spectral_flatness)
    return librosa_stub


class AnalyzeContractTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        import numpy as np
        cls.np = np
        cls.mod = _load_analyze_module()
        cls._orig_librosa = cls.mod.librosa
        if cls.mod.librosa is None:
            cls.mod.librosa = _make_stub_librosa(np)

    @classmethod
    def tearDownClass(cls):
        cls.mod.librosa = cls._orig_librosa

    def test_pure_silence_produces_valid_beatmap_and_zero_waveform(self):
        with tempfile.TemporaryDirectory() as tmp:
            wav_path = Path(tmp) / "silence.wav"
            out_path = Path(tmp) / "silence.beatmap"
            _write_pcm16_wav(wav_path, [0.0] * 44100, sample_rate=44100)

            buf = io.StringIO()
            with redirect_stdout(buf):
                beatmap = self.mod.analyze(str(wav_path), str(out_path), include_waveform=True, style="auto")

            self.assertEqual(1, beatmap["version"])
            self.assertEqual(44100, beatmap["meta"]["sample_rate"])
            self.assertEqual(120.0, beatmap["meta"]["bpm"])
            self.assertEqual(0.0, beatmap["meta"]["bpm_confidence"])
            self.assertIn("beat_times_ms", beatmap["meta"])
            self.assertEqual([], beatmap["meta"]["beat_times_ms"])
            self.assertEqual([], beatmap["beats"])
            self.assertGreaterEqual(len(beatmap["sections"]), 1)
            self.assertIn("waveform_preview", beatmap)
            self.assertTrue(all(v == 0.0 for v in beatmap["waveform_preview"]["data"]))
            self.assertIn("PROGRESS WRITE_BEATMAP", buf.getvalue())

    def test_ultra_short_audio_under_10ms_never_divides_by_zero(self):
        with tempfile.TemporaryDirectory() as tmp:
            wav_path = Path(tmp) / "short.wav"
            out_path = Path(tmp) / "short.beatmap"
            # 5 ms @ 44.1kHz = 220 samples (< 10 ms -> previously crashed with ZeroDivisionError)
            samples = [0.6 * math.sin(2.0 * math.pi * 440.0 * i / 44100.0) for i in range(220)]
            _write_pcm16_wav(wav_path, samples, sample_rate=44100)

            with redirect_stdout(io.StringIO()):
                beatmap = self.mod.analyze(str(wav_path), str(out_path), include_waveform=True, style="acoustic")

            self.assertGreaterEqual(beatmap["meta"]["duration_ms"], 1)
            self.assertGreaterEqual(len(beatmap["waveform_preview"]["data"]), 1)
            self.assertGreaterEqual(len(beatmap["sections"]), 1)

    def test_high_sample_rate_96khz_preserves_sample_rate_and_beats(self):
        with tempfile.TemporaryDirectory() as tmp:
            wav_path = Path(tmp) / "hi_res_96k.wav"
            out_path = Path(tmp) / "hi_res_96k.beatmap"
            sr = 96000
            samples = [0.0] * sr
            # Inject 3 clean impulse bursts across 1 second
            for pulse_sec in (0.1, 0.4, 0.7):
                start = int(pulse_sec * sr)
                for j in range(256):
                    samples[start + j] = 0.8 * math.sin(2.0 * math.pi * 120.0 * j / sr)
            _write_pcm16_wav(wav_path, samples, sample_rate=sr)

            with redirect_stdout(io.StringIO()):
                beatmap = self.mod.analyze(str(wav_path), str(out_path), include_waveform=True, style="electronic")

            self.assertEqual(96000, beatmap["meta"]["sample_rate"])
            self.assertEqual(1000, beatmap["meta"]["duration_ms"])
            self.assertGreater(beatmap["meta"]["bpm"], 0.0)
            self.assertGreaterEqual(len(beatmap["sections"]), 1)

    def test_non_ascii_path_and_cli_result_contract(self):
        with tempfile.TemporaryDirectory() as tmp:
            wav_path = Path(tmp) / "测试目录_日本語" / "节奏测试_曲目.wav"
            out_path = Path(tmp) / "输出目录" / "结果.beatmap"
            samples = [0.4 * math.sin(2.0 * math.pi * 220.0 * i / 22050.0) for i in range(22050)]
            _write_pcm16_wav(wav_path, samples, sample_rate=22050)

            orig_argv = sys.argv
            sys.argv = ["analyze.py", str(wav_path), str(out_path), "--waveform"]
            buf = io.StringIO()
            try:
                with redirect_stdout(buf):
                    self.mod.main()
            finally:
                sys.argv = orig_argv

            self.assertTrue(out_path.is_file())
            written = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertEqual("节奏测试_曲目.wav", written["meta"]["source_file"])
            lines = [line for line in buf.getvalue().splitlines() if line.strip()]
            result_lines = [line for line in lines if line.startswith("RESULT ")]
            self.assertEqual(1, len(result_lines))
            summary = json.loads(result_lines[0][len("RESULT "):])
            self.assertEqual(written["meta"]["bpm"], summary["bpm"])
            self.assertEqual(written["meta"]["duration_ms"], summary["duration_ms"])

    def test_corrupt_header_and_missing_file_exit_cleanly_with_error_protocol(self):
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "does_not_exist.wav"
            out_path = Path(tmp) / "out.beatmap"
            buf = io.StringIO()
            with redirect_stdout(buf):
                with self.assertRaises(SystemExit) as ctx:
                    self.mod.analyze(str(missing), str(out_path), include_waveform=False)
            self.assertEqual(2, ctx.exception.code)
            self.assertIn("ERROR ", buf.getvalue())

            corrupt = Path(tmp) / "corrupt.wav"
            corrupt.write_bytes(b"NOT_A_VALID_RIFF_WAVE_HEADER_1234567890")
            buf2 = io.StringIO()
            with redirect_stdout(buf2):
                with self.assertRaises(SystemExit) as ctx2:
                    self.mod.analyze(str(corrupt), str(out_path), include_waveform=False)
            self.assertEqual(2, ctx2.exception.code)
            self.assertIn("ERROR ", buf2.getvalue())

    def test_helpers_handle_empty_beats_array_and_numpy2_array_tempo(self):
        self.assertEqual(0, self.mod._nearest_beat_index(self.np.asarray([]), 1.5))
        self.assertEqual(128.5, self.mod._extract_scalar_bpm(self.np.asarray([128.5])))
        self.assertEqual(120.0, self.mod._extract_scalar_bpm(self.np.asarray([0.0])))
        self.assertEqual(120.0, self.mod._extract_scalar_bpm(float("nan")))
        self.assertEqual("intro", self.mod.heuristic_label(0, 2, 0.5, 0, 0))


if __name__ == "__main__":
    unittest.main()
