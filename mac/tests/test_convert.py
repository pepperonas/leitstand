"""convert_line/_color against real iterm2 LineContents built from protobufs."""
import pytest

iterm2 = pytest.importorskip("iterm2")
from iterm2 import api_pb2  # noqa: E402
from iterm2.screen import CellStyle, LineContents  # noqa: E402

from leitstand_iterm.iterm_api import _color, _style, convert_line  # noqa: E402
from leitstand_iterm.protocol import Style  # noqa: E402


def utf16_len(s):
    return len(s.encode("utf-16-le")) // 2


def make_line(cells, styles=None):
    """cells: list of cell strings ("" = cell without code points).

    Like iTerm2 (measured live), num_code_points counts UTF-16 code units:
    a non-BMP emoji counts 2."""
    proto = api_pb2.LineContents(text="".join(cells))
    for c in cells:
        proto.code_points_per_cell.add(num_code_points=utf16_len(c), repeats=1)
    for st in styles or []:
        proto.style.append(st)
    return LineContents(proto)


def plain(n):
    return [api_pb2.CellStyle(repeats=n)]


def test_ascii():
    assert convert_line(make_line(list("abc"), plain(3))) == [{"t": "abc"}]


def test_wide_char_continuation_is_skipped():
    cells = ["漢", "", "字", "", "x"]
    assert convert_line(make_line(cells, plain(5))) == [{"t": "漢字x"}]


def test_emoji_continuation_is_skipped():
    cells = ["🙂", "", "x"]
    assert convert_line(make_line(cells, plain(3))) == [{"t": "🙂x"}]


def test_non_bmp_emoji_does_not_swallow_the_next_cell():
    # Live shape of "🙂AB": cells (2 units)(0)(1)(1). The iterm2 library's own
    # string_at slices Python characters and returns "🙂A" for cell 0.
    line = make_line(["🙂", "", "A", "B"], plain(4))
    assert line.string_at(0) == "🙂A"  # documents the library behaviour we work around
    assert convert_line(line) == [{"t": "🙂AB"}]


def test_styles_stay_on_their_cells_after_a_non_bmp_char():
    styles = [api_pb2.CellStyle(repeats=3), api_pb2.CellStyle(fgStandard=2, repeats=1)]
    assert convert_line(make_line(["🙂", "", "A", "B"], styles)) == [{"t": "🙂A"}, {"t": "B", "fg": 2}]


def test_nul_cells_from_cursor_gaps_are_spaces():
    # Live: printf '\033[2;1Ha\033[2;10Hb' yields NUL cells in the gap.
    cells = ["a"] + ["\x00"] * 8 + ["b"]
    assert convert_line(make_line(cells, plain(10))) == [{"t": "a" + " " * 8 + "b"}]


def test_emoji_with_variation_selector_is_wide():
    cells = ["❤️", "", "x"]
    assert convert_line(make_line(cells, plain(3))) == [{"t": "❤️x"}]


def test_empty_cell_after_narrow_char_is_a_space():
    # Never-written cells in a gap (cursor positioning) must keep columns.
    cells = ["a", "", "", "b"]
    assert convert_line(make_line(cells, plain(4))) == [{"t": "a  b"}]


def test_empty_cell_at_line_start_is_a_space():
    assert convert_line(make_line(["", "", "x"], plain(3))) == [{"t": "  x"}]


def test_combining_mark_stays_in_its_cell():
    # The mark stays with its base and the cell is composed (NFC): "é" as one code point.
    cells = ["é", "x"]
    assert convert_line(make_line(cells, plain(2))) == [{"t": "\u00e9x"}]


def test_box_and_braille():
    cells = list("╭─⣽ü")
    assert convert_line(make_line(cells, plain(4))) == [{"t": "╭─⣽ü"}]


def test_missing_style_means_default():
    # style_at returns None beyond the styled cells.
    line = make_line(list("ab"), [])
    assert line.style_at(0) is None
    assert convert_line(line) == [{"t": "ab"}]


def test_styles_and_colors():
    styles = [
        api_pb2.CellStyle(fgStandard=1, bold=True, repeats=1),
        api_pb2.CellStyle(fgRgb=api_pb2.RGBColor(red=255, green=8, blue=0),
                          bgStandard=236, italic=True, underline=True, inverse=True, repeats=1),
        api_pb2.CellStyle(fgAlternate=api_pb2.AlternateColor.Value("DEFAULT"), repeats=1),
    ]
    assert convert_line(make_line(list("abc"), styles)) == [
        {"t": "a", "fg": 1, "b": True},
        {"t": "b", "fg": "#ff0800", "bg": 236, "i": True, "u": True, "r": True},
        {"t": "c"},
    ]


def test_color_kinds():
    assert _color(None) is None
    assert _color(CellStyle.Color(standard=0)) == 0
    assert _color(CellStyle.Color(standard=255)) == 255
    rgb = CellStyle.RGBColor(api_pb2.RGBColor(red=1, green=2, blue=255))
    assert _color(CellStyle.Color(rgb=rgb)) == "#0102ff"
    for alt in CellStyle.AlternateColor:
        assert _color(CellStyle.Color(alternate=alt)) is None
    assert _color(CellStyle.Color(placement=3)) is None


def test_style_none_is_default():
    assert _style(None) == Style()


class _NoProtoLine:
    """A LineContents look-alike without the private protobuf (fallback path)."""

    def __init__(self, cells):
        self.cells = cells

    def string_at(self, x):
        return self.cells[x]

    def style_at(self, x):
        return None


def test_fallback_without_protobuf():
    assert convert_line(_NoProtoLine(["漢", "", "a", "\x00", "b"])) == [{"t": "漢a b"}]


def test_decomposed_umlaut_cell_arrives_composed():
    # macOS often hands out "U" + U+0308; a renderer that drops the mark would show "U".
    line = make_line(["Ü", "b"], plain(2))
    assert convert_line(line) == [{"t": "Üb"}]
