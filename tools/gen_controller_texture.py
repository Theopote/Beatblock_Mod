"""Generate 16x16 BeatBlock controller item texture (music pad + eighth note)."""
from pathlib import Path

from PIL import Image

W = H = 16
OUT_PATH = Path(__file__).resolve().parents[1] / (
	"src/main/resources/assets/beatblock/textures/item/beatblock_controller.png"
)

# Transparent where empty; opaque pixels for Minecraft item sprite
K = (0, 0, 0, 0)
OUT = (22, 16, 36, 255)
BODY = (48, 34, 88, 255)
FACE = (70, 52, 122, 255)
HI = (130, 102, 198, 255)
NOTE = (250, 252, 255, 255)
CYAN = (0, 230, 205, 255)
MAG = (236, 40, 148, 255)
INK = (14, 10, 24, 255)


def paint(px, pixels: dict[tuple[int, int], tuple[int, int, int, int]]) -> None:
	for (x, y), c in pixels.items():
		if 0 <= x < W and 0 <= y < H:
			px[x, y] = c


def main() -> None:
	img = Image.new("RGBA", (W, H), K)
	px = img.load()
	p: dict[tuple[int, int], tuple[int, int, int, int]] = {}

	def setp(x: int, y: int, c: tuple[int, int, int, int]) -> None:
		p[x, y] = c

	# Rounded pad outline + fill
	for x in range(2, 14):
		setp(x, 1, OUT)
		setp(x, 14, OUT)
	for y in range(2, 14):
		setp(1, y, OUT)
		setp(14, y, OUT)
	for y in range(2, 14):
		for x in range(2, 14):
			setp(x, y, BODY)
	for y in range(3, 13):
		for x in range(3, 13):
			setp(x, y, FACE)
	for x in range(3, 13):
		setp(x, 3, HI)
	# soft corners
	setp(2, 2, OUT)
	setp(13, 2, OUT)
	setp(2, 13, OUT)
	setp(13, 13, OUT)

	# Left EQ bars (beat)
	for y in (10, 11):
		setp(3, y, CYAN)
	for y in range(7, 12):
		setp(4, y, MAG)
	for y in range(9, 12):
		setp(5, y, CYAN)
	setp(3, 9, INK)
	setp(4, 6, INK)
	setp(5, 8, INK)

	# Eighth note — head (filled oval)
	for x, y in (
		(8, 10), (9, 10), (10, 10),
		(7, 11), (8, 11), (9, 11), (10, 11),
		(8, 12), (9, 12),
	):
		setp(x, y, NOTE)
	# head outline
	setp(7, 10, INK)
	setp(11, 10, INK)
	setp(6, 11, INK)
	setp(11, 11, INK)
	setp(7, 12, INK)
	setp(10, 12, INK)
	setp(8, 13, INK)
	setp(9, 13, INK)
	setp(8, 9, INK)
	setp(9, 9, INK)
	setp(10, 9, INK)

	# Stem (right side of head upward)
	for y in range(4, 11):
		setp(10, y, NOTE)
		setp(11, y, INK)
	setp(9, 4, INK)

	# Flag (curving left from stem top)
	setp(10, 4, NOTE)
	setp(9, 4, NOTE)
	setp(8, 4, MAG)
	setp(9, 5, MAG)
	setp(8, 5, MAG)
	setp(7, 5, CYAN)
	setp(8, 6, CYAN)
	setp(7, 6, INK)
	setp(6, 5, INK)
	setp(9, 3, INK)
	setp(8, 3, INK)

	# Status LEDs
	setp(3, 4, CYAN)
	setp(12, 12, MAG)

	paint(px, p)
	OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
	img.save(OUT_PATH)
	preview = Path(__file__).resolve().parent / "beatblock_controller_preview.png"
	img.resize((256, 256), Image.NEAREST).save(preview)
	print(f"wrote {OUT_PATH} {img.size}")
	print(f"preview {preview}")


if __name__ == "__main__":
	main()
