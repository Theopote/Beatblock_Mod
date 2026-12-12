"""Generate 16x16 BeatBlock controller item texture (music tablet + eighth note)."""
from pathlib import Path

from PIL import Image

W = H = 16
OUT_PATH = Path(__file__).resolve().parents[1] / (
	"src/main/resources/assets/beatblock/textures/item/beatblock_controller.png"
)

OUT = (18, 14, 28, 255)
BODY = (45, 32, 78, 255)
FACE = (62, 48, 110, 255)
ACC = (0, 229, 200, 255)
MAG = (233, 30, 140, 255)
NOTE = (245, 248, 255, 255)
SHAD = (32, 22, 58, 255)
HI = (120, 95, 190, 255)


def main() -> None:
	img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
	px = img.load()

	def put(x: int, y: int, c: tuple[int, int, int, int]) -> None:
		if 0 <= x < W and 0 <= y < H:
			px[x, y] = c

	for x in range(2, 14):
		put(x, 1, OUT)
		put(x, 14, OUT)
	for y in range(2, 14):
		put(1, y, OUT)
		put(14, y, OUT)
	put(2, 2, OUT)
	put(13, 2, OUT)
	put(2, 13, OUT)
	put(13, 13, OUT)

	for y in range(2, 14):
		for x in range(2, 14):
			if (x, y) in ((2, 2), (13, 2), (2, 13), (13, 13)):
				continue
			put(x, y, BODY)

	for y in range(3, 13):
		for x in range(3, 13):
			put(x, y, FACE)

	for x in range(3, 13):
		put(x, 3, HI)

	# Beat / EQ bars
	for x, yt, yb, c in (
		(4, 10, 11, ACC),
		(5, 8, 11, MAG),
		(6, 9, 11, ACC),
	):
		for y in range(yt, yb + 1):
			put(x, y, c)
		put(x, yt - 1, OUT)

	# Eighth-note head
	for x, y in ((9, 10), (10, 10), (11, 10), (9, 11), (10, 11), (11, 11)):
		put(x, y, NOTE)
	put(8, 10, OUT)
	put(12, 10, OUT)
	put(8, 11, OUT)
	put(12, 11, OUT)
	put(9, 12, OUT)
	put(10, 12, OUT)
	put(11, 12, OUT)
	put(9, 9, OUT)
	put(10, 9, OUT)
	put(11, 9, SHAD)

	# Stem
	for y in range(4, 10):
		put(11, y, NOTE)
	for y in range(4, 10):
		put(12, y, OUT)
	put(10, 4, OUT)

	# Flag
	put(11, 4, NOTE)
	put(10, 4, NOTE)
	put(9, 5, NOTE)
	put(10, 5, MAG)
	put(9, 6, MAG)
	put(8, 6, MAG)
	put(8, 5, OUT)
	put(7, 6, OUT)
	put(8, 7, OUT)

	# Tiny companion note
	put(7, 8, NOTE)
	put(8, 8, NOTE)
	put(7, 7, OUT)
	put(8, 7, ACC)

	# LED accents
	put(3, 4, ACC)
	put(12, 12, MAG)

	OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
	img.save(OUT_PATH)
	print(f"wrote {OUT_PATH} {img.size} {img.mode}")


if __name__ == "__main__":
	main()
