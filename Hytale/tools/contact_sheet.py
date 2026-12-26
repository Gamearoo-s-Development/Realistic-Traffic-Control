#!/usr/bin/env python3
"""Renders every generated RTC_ icon into one labelled sheet for quick review.

Usage: python tools/contact_sheet.py [out.png]
"""
import os
import sys

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
ICONS = os.path.join(os.path.dirname(HERE), 'src', 'main', 'resources', 'Common', 'Icons', 'ItemsGenerated')


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(HERE), 'build', 'icon_sheet.png')
    files = sorted(f for f in os.listdir(ICONS) if f.startswith('RTC_'))
    cols, cell = 10, 128
    rows = (len(files) + cols - 1) // cols
    sheet = Image.new('RGBA', (cols * cell, rows * (cell + 14)), (60, 60, 70, 255))
    draw = ImageDraw.Draw(sheet)
    for i, f in enumerate(files):
        im = Image.open(os.path.join(ICONS, f)).convert('RGBA').resize((cell, cell), Image.Resampling.NEAREST)
        x, y = (i % cols) * cell, (i // cols) * (cell + 14)
        sheet.alpha_composite(im, (x, y))
        draw.text((x + 2, y + cell), f[4:-4][:20], fill=(255, 255, 255, 255))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    sheet.save(out)
    print(out, len(files))


if __name__ == '__main__':
    main()
