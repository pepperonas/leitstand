from pathlib import Path

import pytest

from leitstand_iterm import classify

RULE = "─" * 80
PANES = Path(__file__).resolve().parents[2] / "agent" / "testdata" / "panes"


def _fixtures():
    files = sorted(PANES.glob("*-*.txt"))
    assert files, f"no pane fixtures under {PANES}"
    return files


@pytest.mark.parametrize("path", _fixtures(), ids=lambda p: p.stem)
def test_each_fixture_yields_its_own_status(path):
    tool, expected = path.stem.split("-", 1)
    lines = path.read_text(encoding="utf-8").splitlines()
    assert classify.status(tool, lines) == expected


def test_fixtures_cover_claude_and_agy_in_every_status():
    stems = {p.stem for p in _fixtures()}
    for tool in ("claude", "agy"):
        for status in ("waiting", "running", "done"):
            assert f"{tool}-{status}" in stems


@pytest.mark.parametrize(
    "job,cmd,expected",
    [
        ("2.1.346", "claude --dangerously-skip-permissions", "claude"),
        ("claude", "claude", "claude"),
        ("node", "node /opt/homebrew/bin/claude --resume", "claude"),
        ("node", "node server.js claude", "shell"),
        ("2.1.346", "/Users/m/.local/bin/claude", "claude"),
        ("zsh", "zsh -c codex", "shell"),
        ("vim", "vim claude agy codex", "shell"),
        ("codex", "codex --yolo", "codex"),
        ("agy", "agy --model gemini", "agy"),
        ("zsh", "-zsh", "shell"),
        ("bash", "bash", "shell"),
        ("vim", "vim notes.txt", "shell"),
        ("", "", "shell"),
        (None, None, "shell"),
    ],
)
def test_tool(job, cmd, expected):
    assert classify.tool(job, cmd) == expected


def test_version_job_name_alone_is_not_claude():
    # A version-like job name without a claude command line is some other program.
    assert classify.tool("1.2.3", "python3 server.py") == "shell"


@pytest.mark.parametrize("tool", ["claude", "agy", "codex"])
def test_unknown_screen_is_unknown(tool):
    assert classify.status(tool, ["$ ls", "foo  bar", "$"]) == "unknown"
    assert classify.status(tool, []) == "unknown"


def test_shell_is_always_unknown():
    assert classify.status("shell", ["esc to interrupt"]) == "unknown"


def test_only_the_bottom_of_the_screen_counts():
    # Scrollback text that merely quotes a footer must not decide the status.
    lines = ["esc to interrupt"] + ["text"] * 40 + [RULE, "❯ ", RULE, "  ? for shortcuts"]
    assert classify.status("claude", lines) == "done"


def test_codex_running_footer():
    assert classify.status("codex", ["• Working (3s • esc to interrupt)", "› "]) == "running"



def test_claude_idle_with_bypass_footer_and_statusline_is_done():
    # Shape seen live: prompt box, mode line, then a custom status line below.
    lines = ["⏺ Fertig.", "", RULE, "❯ ", RULE,
             "  ⏵⏵ bypass permissions on (shift+tab to cycle)",
             "  ~/proj  main  Opus", "  ctx 41%", "  12:04"]
    assert classify.status("claude", lines) == "done"


def test_claude_idle_with_typed_but_unsent_text_is_done():
    lines = [RULE, "❯ half a prompt", RULE, "  ⏵⏵ bypass permissions on"]
    assert classify.status("claude", lines) == "done"


def test_claude_running_with_bypass_footer():
    lines = ["✻ Thinking… (4s)", RULE, "❯ ", RULE,
             "  ⏵⏵ bypass permissions on · esc to interrupt", "  ~/proj"]
    assert classify.status("claude", lines) == "running"


def test_agy_idle_prompt_box_without_shortcuts_hint_is_done():
    lines = ["● Done.", "", "  tab to switch · shift+tab mode", "", RULE, ">", RULE, "  ok"]
    assert classify.status("agy", lines) == "done"


def test_codex_idle_footer_is_done():
    assert classify.status("codex", ["› ", "", "  ? for shortcuts"]) == "done"


def test_codex_approval_dialog_is_waiting():
    lines = [
        "  Would you like to run the following command?",
        "  $ rm -rf build/",
        "  › 1. Yes, proceed",
        "    2. Yes, and don't ask again for this command in this session",
        "    3. No, and tell Codex what to do differently",
        "  Press enter to confirm or esc to cancel",
    ]
    assert classify.status("codex", lines) == "waiting"


def test_codex_approval_dialog_with_cursor_on_later_option_and_decline_footer():
    lines = [
        "  Would you like to make the following edits?",
        "    1. Yes, just this once",
        "  › 2. No, continue without running it",
        "  enter to submit · esc to decline",
    ]
    assert classify.status("codex", lines) == "waiting"


def test_codex_numbered_prompt_or_output_is_not_waiting():
    # Idle prompt with numbered user input has the shortcuts footer, not the approval footer.
    idle = ["› 1. first item", "  2. second item", "  ? for shortcuts"]
    assert classify.status("codex", idle) == "done"
    # Running turn quoting an approval menu has esc to interrupt, not esc to cancel.
    busy = ["  › 1. Yes, proceed", "    2. No", "• Working (2s • esc to interrupt)"]
    assert classify.status("codex", busy) == "running"


# --- false "waiting" must not happen (worse than unknown) ----------------

CLAUDE_FOOTER_IDLE = "  ⏵⏵ bypass permissions on (shift+tab to cycle)"
CLAUDE_FOOTER_BUSY = "  ⏵⏵ bypass permissions on · esc to interrupt"


def test_claude_question_in_answer_text_is_not_waiting():
    lines = ["⏺ The build is green.", "  Do you want to deploy now?", "  1. yes", "  2. no",
             RULE, "❯ ", RULE, CLAUDE_FOOTER_IDLE, "  ~/proj  main"]
    assert classify.status("claude", lines) == "done"


def test_claude_user_typed_numbered_text_at_prompt_is_not_waiting():
    lines = ["⏺ ok", RULE, "❯ 1. fix the bug", "  2. add a test", RULE,
             "  Esc to cancel", CLAUDE_FOOTER_IDLE]
    assert classify.status("claude", lines) == "done"


def test_claude_running_footer_beats_question_in_output():
    lines = ["⏺ Do you want to see more? Esc to cancel", "❯ 1. a", "  2. b",
             "✻ Thinking… (5s)", RULE, "❯ ", RULE, CLAUDE_FOOTER_BUSY, "  ~/proj"]
    assert classify.status("claude", lines) == "running"


def test_claude_choice_without_cancel_footer_is_not_waiting():
    lines = ["⏺ Options:", " ❯ 1. Yes", "   2. No", "", "some other footer"]
    assert classify.status("claude", lines) != "waiting"


def test_claude_single_numbered_line_is_not_a_dialog():
    lines = [" Do you want to create x?", " ❯ 1. Yes", "", " Esc to cancel"]
    assert classify.status("claude", lines) != "waiting"


def test_agy_quoted_choice_in_output_is_not_waiting():
    lines = ["● Here is the menu:", "> 1. first", "  2. second", RULE, ">", RULE,
             "? for shortcuts"]
    assert classify.status("agy", lines) == "done"


def test_agy_user_typed_number_at_prompt_is_not_waiting():
    lines = ["● Done.", RULE, "> 1. fix it", "  2. test it", RULE, "? for shortcuts"]
    assert classify.status("agy", lines) == "done"


def test_agy_choice_without_navigate_footer_is_not_waiting():
    lines = ["Allow it?", "> 1. Yes", "  2. No", "", "esc to cancel"]
    assert classify.status("agy", lines) != "waiting"


def test_claude_box_with_labelled_rule_and_long_status_footer():
    # Live shape: the rule may end in a label, and a custom status line can
    # add several lines below the mode line.
    lines = ["⏺ ok", RULE + " proj ──", "❯ ", RULE, CLAUDE_FOOTER_IDLE,
             "  a", "  b", "  c", "⏺ d", "  e", "  f"]
    assert classify.status("claude", lines) == "done"


def test_agy_box_followed_by_a_status_block_and_rule():
    lines = ["● x", RULE, ">", RULE, "● working on it", RULE, "esc to cancel"]
    assert classify.status("agy", lines) == "running"


# --- dialogs with the cursor on another option (derived from the real recordings)

DERIVED = Path(__file__).resolve().parent / "fixtures"


@pytest.mark.parametrize("name", ["claude-waiting-cursor2", "claude-waiting-cursor3",
                                  "agy-waiting-cursor2"])
def test_dialog_with_cursor_on_a_later_option_is_waiting(name):
    tool_name = name.split("-", 1)[0]
    lines = (DERIVED / f"{name}.txt").read_text(encoding="utf-8").splitlines()
    assert classify.status(tool_name, lines) == "waiting"


def test_dialog_options_with_wrapped_descriptions():
    lines = [" Do you want to run this?", "   1. Yes",
             "      runs the command once", "      in the project folder",
             "      and shows the output", " ❯ 2. No, and tell Claude what to do",
             "      differently", "", " Esc to cancel · Tab to amend"]
    assert classify.status("claude", lines) == "waiting"


def test_cursor_on_option_without_a_visible_pair_is_not_waiting():
    lines = [" Something", " ❯ 2. No", "", " Esc to cancel"]
    assert classify.status("claude", lines) != "waiting"


def test_options_too_far_apart_are_not_one_dialog():
    lines = ["   1. first"] + [f"      text {i}" for i in range(8)] + [
        " ❯ 2. second", " Esc to cancel"]
    assert classify.status("claude", lines) != "waiting"


def test_claude_running_with_custom_statusline_and_spinner_above_box():
    # Custom status lines in Claude Code replace "esc to interrupt" below the box;
    # the active spinner (with ellipsis) right above the box still marks it running.
    lines = [
        "✻ Cogitated for 1s · done 4:52",
        "❯ build and test",
        "✻ Roosting… (12s · thinking with medium effort)",
        "  ⎿  ● Running ./gradlew testDebugUnitTest",
        RULE,
        "❯\xa0",
        RULE,
        "\x00\x00⏵⏵ bypass permissions on (shift+tab to cycle)",
        "\x00\x005h ░░░░░░  0%   7d ██████░░  59%",
        "\x00\x00Σ today +48.8k new",
        "\x00\x00⎇ main · commit 1h ago",
    ]
    assert classify.status("claude", lines) == "running"


def test_claude_past_tense_spinner_above_box_is_done():
    lines = [
        "✻ Cogitated for 20m 16s · done 10:30",
        "※ recap: Everything is green.",
        RULE,
        "❯",
        RULE,
        "  ⏵⏵ bypass permissions on (shift+tab to cycle)",
        "  ⎇ main · commit 1h ago",
    ]
    assert classify.status("claude", lines) == "done"


def test_codex_running_with_two_line_footer_below_prompt():
    # Live Codex shape: "Working (... • esc to interrupt)" sits above "› ", while two
    # status lines (including "? for shortcuts") remain below the prompt.
    lines = [
        "• Working (14s • esc to interrupt)",
        "› Ask Codex to do anything",
        "  GPT-6.3-Astra low · ~/projects/app",
        "  ← for agents · ? for shortcuts",
    ]
    assert classify.status("codex", lines) == "running"


def test_iterm_nul_padded_rows_and_gaps_do_not_break_classification():
    # iTerm2 leaves NUL (\x00) for cursor-skipped cells and cleared bottom rows.
    lines = [
        "\x00\x00" + RULE,
        "\x00\x00>",
        "\x00\x00" + RULE,
        "esc\x00to\x00cancel" + "\x00" * 60,
    ] + ["\x00" * 80 for _ in range(18)]
    assert classify.status("agy", lines) == "running"



def test_codex_queued_question_above_composer():
    from leitstand_iterm import classify
    rows = ["• Working (24s • esc to interrupt)", "• Queued follow-up inputs",
            "? 1 question", "⇧← to answer", "› Ask Codex to do anything", "Plan mode"]
    assert classify.status("codex", rows) == "waiting"
    assert classify.hint("codex", rows, "waiting") == "queued"
    assert not classify.queued(rows + ["new activity", "› next"])
    assert not classify.queued(rows[:3] + rows[4:])
    assert classify.hint("claude", rows, "running") is None


def test_claude_subscription_hint():
    lines = ["Claude Code can’t use your Claude sub", "scription, usually because a payment is past due"]
    assert classify.hint("claude", lines, "done") == "subscription"
    assert classify.hint("codex", lines, "done") is None
    assert classify.hint("claude", lines, "running") is None
    assert classify.hint("claude", lines + ["❯ Next task"], "done") is None
    assert classify.hint("claude", ["https://claude.ai/settings/billing"], "done") is None


def test_codex_running_with_queued_normal_followup_inputs():
    rows = [
        "• Working (24s • esc to interrupt)",
        "• Queued follow-up inputs",
        "  ↳ also update the changelog",
        "  ⌥↑ edit",
        "› Ask Codex to do anything",
        "  gpt-5.4 high · ~/proj",
    ]
    assert classify.status("codex", rows) == "running"


def test_narrow_phone_wrapped_spinner_above_box_is_still_running():
    claude_wrapped = [
        "✻ Accomplishing… (1m 24s · ↓ 2.4k tokens ·",
        "thinking with high effort)",
        RULE,
        "❯",
        RULE,
        "  ⏵⏵ bypass permissions on",
    ]
    agy_wrapped = [
        "⢿  1/6 steps · Running command: pytest",
        "mac/tests/test_server.py ...",
        RULE,
        ">",
        RULE,
        "  Gemini 4 Neon",
    ]
    assert classify.status("claude", claude_wrapped) == "running"
    assert classify.status("agy", agy_wrapped) == "running"


def test_scrollback_options_above_active_input_box_do_not_trigger_waiting():
    rows = [
        "Do you want to proceed?",
        "❯ 1. Yes",
        "  2. No",
        RULE,
        "❯ ",
        RULE,
        "  Esc to cancel",
    ]
    assert classify.status("claude", rows) == "done"


def _claude_idle(mode_line, *above, status_line="  5h 27% · 3 agents configured · 2 shells open"):
    return ["⏺ Der Upload startet von selbst.", *above, "─" * 40, "❯ ", "─" * 40, mode_line, status_line]


def test_claude_background_work_keeps_done_but_is_marked():
    for mode in ("  ⏵⏵ bypass permissions on · 1 shell · ↓ to manage",
                 "  ⏵⏵ accept edits on · 2 shells, 1 monitor · ↓ to manage",
                 "  ⏵⏵ bypass permissions on · 1 background agent",
                 "  1 shell"):
        lines = _claude_idle(mode)
        assert classify.status("claude", lines) == "done", mode
        assert classify.hint("claude", lines, "done") == "background", mode


def test_claude_without_background_work_is_plain_done():
    # Neither the answer, an old "still running" line nor a custom status line counts.
    lines = _claude_idle("  ⏵⏵ bypass permissions on (shift+tab to cycle)",
                         "✻ Worked for 12s · done 5:13 · 1 shell still running")
    assert classify.status("claude", lines) == "done"
    assert classify.hint("claude", lines, "done") is None
    assert classify.hint("claude", _claude_idle("  ⏵⏵ on · 1 shell · ↓ to manage"), "running") is None


def test_codex_background_terminals_are_marked():
    footer = ["› Ask Codex to do anything", "  GPT medium · ~/claude/x", "  ← for agents · ? for shortcuts"]
    for line in ("  5 background terminals running · /ps to view · /stop to close",
                 "  1 background terminal running · /ps to view · /stop to close"):
        lines = ["■ You’ve hit your usage limit.", line, *footer]
        assert classify.status("codex", lines) == "done"
        assert classify.hint("codex", lines, "done") == "background"
    old = ["  1 background terminal running · /ps to view", "• Fertig.", "", "• Noch ein Absatz.", *footer]
    assert classify.hint("codex", old, "done") is None


def test_a_failure_outranks_background_work():
    lines = _claude_idle("  ⏵⏵ bypass permissions on · 1 shell · ↓ to manage", "  BUILD FAILED")
    assert classify.hint("claude", lines, "done") == "error"
