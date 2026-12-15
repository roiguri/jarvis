"""Unit tests for `gateway.channels.telegram.markdown_to_html`."""

from __future__ import annotations

from gateway.channels.telegram.markdown_to_html import convert


def test_escapes_html_special_characters():
    assert convert("a < b & c > d") == "a &lt; b &amp; c &gt; d"


def test_inline_formatting_bold_italic_strike_and_links():
    text = "***both*** **bold** *italic* _under_ ~~gone~~ [Jarvis](https://example.com/a)"
    out = convert(text)
    assert "<b><i>both</i></b>" in out
    assert "<b>bold</b>" in out
    assert "<i>italic</i>" in out
    assert "<i>under</i>" in out
    assert "<s>gone</s>" in out
    assert '<a href="https://example.com/a">Jarvis</a>' in out


def test_inline_code_protects_underscores_and_escapes_html():
    out = convert("Check `chat_history_v2.jsonl` and `<tag>`")
    assert out == "Check <code>chat_history_v2.jsonl</code> and <code>&lt;tag&gt;</code>"


def test_fenced_code_blocks_with_and_without_language():
    md = "```python\nif a < b:\n    print('ok')\n```\n```\nplain <x>\n```"
    out = convert(md)
    assert (
        '<pre><code class="language-python">if a &lt; b:\n    print(&#x27;ok&#x27;)</code></pre>'
        in out
    )
    assert "<pre>plain &lt;x&gt;</pre>" in out


def test_unclosed_code_fence_dumps_lines_safely():
    out = convert("```\nline 1\nline 2")
    assert out == "line 1\nline 2"


def test_headings_lists_and_horizontal_rule():
    md = "# Title\n- item one\n  - nested **two**\n1. first\n---"
    out = convert(md)
    assert out == "<b>Title</b>\n• item one\n  • nested <b>two</b>\n1. first\n─────────────────"
