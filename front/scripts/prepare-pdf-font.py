"""Prepare the local CJK fallback from Google Fonts' OFL Noto Sans SC variable TTF.

Usage: python scripts/prepare-pdf-font.py PATH_TO_NotoSansSC_SOURCE.ttf
Requires fonttools. Existing PDF fonts are preserved during object moves.
"""
from pathlib import Path
import sys
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from fontTools import subset

source = Path(sys.argv[1]).resolve()
target = Path(__file__).resolve().parents[1] / 'public/pdf-editor/NotoSansSC-Regular.ttf'
font = TTFont(source)
instantiateVariableFont(font, {'wght': 400}, inplace=True)
characters = set(range(0x20, 0x250)) | set(range(0x2000, 0x2070)) | set(range(0x3000, 0x3040)) | set(range(0xFF00, 0xFFEF))
for high in range(0xA1, 0xF8):
    for low in range(0xA1, 0xFF):
        try:
            characters.add(ord(bytes([high, low]).decode('gb2312')))
        except (UnicodeDecodeError, TypeError):
            pass
options = subset.Options()
options.retain_gids = True
subsetter = subset.Subsetter(options=options)
subsetter.populate(unicodes=characters)
subsetter.subset(font)
for identifier, name in [(1, 'GetJobs Sans SC'), (2, 'Regular'), (4, 'GetJobs Sans SC Regular'), (6, 'GetJobsSansSC-Regular')]:
    font['name'].setName(name, identifier, 3, 1, 0x409)
font.save(target)
print(f'{target}: {target.stat().st_size} bytes, {len(font.getBestCmap())} mapped characters')
