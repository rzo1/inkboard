"""Regenerates the synthetic photo fixtures of the photo module's tests (no real photos, no personal data).

    python3 -I make_fixtures.py   (in this directory; needs Pillow, plus macOS 'sips' for the HEIC sample)

All pictures are drawn here: a light gradient with a black 100 x 100 block in the top-left corner of the
*stored* pixels, so the tests can see where the block ends up after the EXIF orientation is applied.
GPS coordinates and camera names are made up.
"""
import subprocess
from fractions import Fraction

from PIL import Image, ImageDraw


def gradient(width, height, block=True):
    image = Image.new("RGB", (width, height))
    pixels = image.load()
    for y in range(height):
        for x in range(width):
            pixels[x, y] = (200 + x * 40 // width, 190 + y * 50 // height, 170 + (x + y) * 60 // (width + height))
    if block:
        ImageDraw.Draw(image).rectangle([0, 0, 99, 99], fill=(0, 0, 0))
    return image


def rational(value):
    return Fraction(value).limit_denominator(1000000)


def exif(orientation, taken, gps=False):
    data = Image.Exif()
    data[0x0112] = orientation          # Orientation
    data[0x010F] = "Inkboard Test"      # Make
    data[0x0110] = "Fixture Cam"        # Model
    data[0x0132] = taken                # DateTime
    ifd = data.get_ifd(0x8769)          # Exif IFD
    ifd[0x9003] = taken                 # DateTimeOriginal
    if gps:
        gps_ifd = data.get_ifd(0x8825)
        gps_ifd[1] = "N"
        gps_ifd[2] = (rational(48), rational(30), rational(12.5))
        gps_ifd[3] = "E"
        gps_ifd[4] = (rational(9), rational(10), rational(30.25))
    return data


raw = gradient(400, 200)
raw.save("orient6-gps.jpg", quality=92, exif=exif(6, "2025:08:15 14:30:00", gps=True))
raw.save("orient8.jpg", quality=92, exif=exif(8, "2024:12:24 18:00:00"))
gradient(640, 480, block=False).save("plain.jpg", quality=90)

# color models and codings phones and editors produce: left half red, right half white, black block top left
rgb = Image.new("RGB", (320, 240), (255, 255, 255))
draw = ImageDraw.Draw(rgb)
draw.rectangle([0, 0, 159, 239], fill=(220, 0, 0))
draw.rectangle([0, 0, 59, 59], fill=(0, 0, 0))
rgb.save("progressive.jpg", quality=90, progressive=True)
rgb.convert("L").save("gray.jpg", quality=90)

# CMYK (Adobe APP14, transform 0): Pillow stores the ink values inverted, as Photoshop does
cmyk = Image.new("CMYK", (320, 240), (0, 0, 0, 0))
draw = ImageDraw.Draw(cmyk)
draw.rectangle([0, 0, 159, 239], fill=(0, 255, 255, 0))
draw.rectangle([0, 0, 59, 59], fill=(0, 0, 0, 255))
cmyk.save("cmyk.jpg", quality=92)


def rgb2ycc(r, g, b):
    y = 0.299 * r + 0.587 * g + 0.114 * b
    cb = -0.168736 * r - 0.331264 * g + 0.5 * b + 128
    cr = 0.5 * r - 0.418688 * g - 0.081312 * b + 128
    return tuple(max(0, min(255, round(v))) for v in (y, cb, cr))


def ycck(ink):
    """The four stored components of an ink (C, M, Y, K) in an Adobe YCCK JPEG (transform 2)."""
    raw = [255 - v for v in ink]                 # Adobe stores inverted ink
    y, cb, cr = rgb2ycc(255 - raw[0], 255 - raw[1], 255 - raw[2])
    return (y, cb, cr, raw[3])


# YCCK: written as CMYK with the stored components chosen so that libjpeg's YCCK->CMYK conversion gives the inks
# above, then the Adobe transform flag patched from 0 (CMYK) to 2 (YCCK)
stored = Image.new("CMYK", (320, 240), tuple(255 - v for v in ycck((0, 0, 0, 0))))
draw = ImageDraw.Draw(stored)
draw.rectangle([0, 0, 159, 239], fill=tuple(255 - v for v in ycck((0, 255, 255, 0))))
draw.rectangle([0, 0, 59, 59], fill=tuple(255 - v for v in ycck((0, 0, 0, 255))))
stored.save("ycck.jpg", quality=95, subsampling=0)
data = bytearray(open("ycck.jpg", "rb").read())
adobe = data.index(b"Adobe")
assert data[adobe - 4:adobe - 2] == b"\xff\xee"
data[adobe + 11] = 2                             # APP14: "Adobe", version(2), flags0(2), flags1(2), transform(1)
open("ycck.jpg", "wb").write(bytes(data))

# decompression bomb: a valid small JPEG whose frame header claims 60000 x 60000 (3.6 gigapixels)
data = bytearray(open("plain.jpg", "rb").read())
pos = 2
while True:
    marker = data[pos + 1]
    length = (data[pos + 2] << 8) | data[pos + 3]
    if marker in (0xC0, 0xC1, 0xC2):
        data[pos + 5:pos + 9] = (60000).to_bytes(2, "big") + (60000).to_bytes(2, "big")
        break
    pos += 2 + length
open("bomb.jpg", "wb").write(bytes(data))

# non-JPEG uploads that must be refused (sniffed from the bytes): PNG, WebP, GIF, text, HEIC
alpha = Image.new("RGBA", (300, 200), (0, 0, 0, 0))
ImageDraw.Draw(alpha).rectangle([150, 0, 299, 199], fill=(0, 0, 255, 255))
alpha.save("rejected/alpha.png")
Image.new("RGB", (32, 24), (10, 20, 30)).save("rejected/photo.webp", quality=90)
Image.new("RGB", (40, 30), (10, 20, 30)).save("rejected/anim.gif")
with open("rejected/not-an-image.txt", "wb") as out:
    out.write(b"Hello, this is plain text and not a picture.\n")

subprocess.run(["sips", "-s", "format", "heic", "plain.jpg", "--out", "rejected/sample.heic"], check=True,
               stdout=subprocess.DEVNULL)
