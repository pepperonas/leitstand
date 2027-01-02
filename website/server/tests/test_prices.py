"""The price service. Run: python3 -m pytest website/server/tests (or: python3 website/server/tests/test_prices.py)."""
import importlib.util
import json
from pathlib import Path

HERE = Path(__file__).parent
spec = importlib.util.spec_from_file_location("prices", HERE.parent / "leitstand-prices.py")
prices = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prices)
SEED = json.loads((HERE.parents[2] / "app/src/main/resources/prices.json").read_text())
PAGES = {p: (HERE / "fixtures" / f"{p}.md").read_text() for p in prices.PAGES}
NOW = prices.datetime(2027, 1, 2, 12, tzinfo=prices.timezone.utc).timestamp()
DAY = 86400


def web(pages=None, lite=None, dev=None):
    """The internet as it was when the fixtures were taken; ``None`` for a page: it cannot be reached."""
    texts = {**PAGES, **(pages or {})}

    def fetch(url):
        if url in (prices.LITELLM, prices.MODELS_DEV):
            own = lite if url == prices.LITELLM else dev
            if own is None:
                raise OSError("down")
            return json.dumps(own).encode()
        text = texts[next(p for p, u in prices.PAGES.items() if u == url)]
        if text is None:
            raise OSError("down")
        return text.encode()
    return fetch


def lite(model, i, r, o, provider="anthropic"):
    return {model: {"litellm_provider": provider, "input_cost_per_token": i / 1e6, "cache_read_input_token_cost": r / 1e6, "output_cost_per_token": o / 1e6}}


def dev(model, i, r, o, provider="anthropic"):
    return {provider: {"models": {model: {"cost": {"input": i, "cache_read": r, "output": o}}}}}


def run(fetch, book=None, state=None, now=NOW):
    return prices.run(SEED, book, state or {}, fetch, now)


DEARER = PAGES["anthropic"].replace("| Claude Opus 5.6 | $4 / MTok | $5 / MTok | $8 / MTok | $0.20", "| Claude Opus 5.6 | $6 / MTok | $7.50 / MTok | $12 / MTok | $0.30")
assert DEARER != PAGES["anthropic"]


def test_pages_are_read():
    a, o, g = (prices.READERS[p](PAGES[p]) for p in ("anthropic", "openai", "google"))
    assert a["claude-opus-5-6"] == [{"from": None, "price": [4, 0.2, 5, 8, 20], "fast": [8, 0.4, 10, 16, 40]}]
    assert a["claude-haiku-5-5"][0]["long"] == {"over": 100000, "price": [0.5, 0.05, 0.625, 1, 2.5]}
    assert a["claude-sonnet-4"][0]["price"][0] == 3 and "fast" not in a["claude-sonnet-5-6"][0]
    assert o["gpt-6.3-astra"] == [{"from": None, "price": [8, 0.4, 10, 20, 40], "long": {"over": 272000, "price": [16, 0.8, 20, 40, 60]}, "fast": [16, 0.8, 20, 40, 80]}]
    assert o["gpt-5.2"][0]["price"] == [1.75, 0.175, 1.75, 1.75, 14] and not any("law" in m or "health" in m for m in o)
    assert g["gemini-3.8-flash"] == [{"from": None, "price": [0.75, 0.075, 0.75, 0.75, 3.75]}, {"from": "2027-01-01", "price": [1.5, 0.15, 1.5, 1.5, 7.5]}]
    assert g["gemini-3.1-pro"][0]["long"] == {"over": 200000, "price": [4, 0.4, 4, 4, 18]}
    assert g["gemini-3.1-flash-lite"][0]["price"] == [0.25, 0.025, 0.25, 0.25, 1.5] and not any("live" in m or "omni" in m for m in g)


def test_seed_is_what_the_pages_say_today():
    book, _, news, wrong = run(web())
    assert news == [] and wrong == [] and book["models"] == SEED["models"]
    assert all(prices.valid(s) for s in SEED["models"].values())
    assert json.loads(prices.dump(book)) == book


def test_confirmed_change_gets_a_date_and_keeps_the_old_price():
    book, state, news, _ = run(web({"anthropic": DEARER}, lite("claude-opus-5-6", 6, 0.3, 20)))
    steps = book["models"]["claude-opus-5-6"]
    assert len(news) == 1 and [s["from"] for s in steps] == [None, "2027-01-02"]
    assert steps[0] == SEED["models"]["claude-opus-5-6"][0] and steps[1]["price"] == [6, 0.3, 7.5, 12, 20]
    # The next check finds nothing new, and a lost webroot or a new start does not lose it either.
    again = run(web({"anthropic": DEARER}), book, state, NOW + 10 * DAY)
    assert again[2] == [] and again[0]["models"] == book["models"]


def test_unconfirmed_change_waits_a_day_and_is_dated_to_the_first_sight():
    book, state, news, _ = run(web({"anthropic": DEARER}))
    assert news == [] and book["models"] == SEED["models"] and list(state["pending"]) == ["claude-opus-5-6"]
    book, state, news, _ = run(web({"anthropic": DEARER}), book, state, NOW + DAY / 2)
    assert news == []
    book, state, news, _ = run(web({"anthropic": DEARER}), book, state, NOW + DAY + 60)
    assert book["models"]["claude-opus-5-6"][-1]["from"] == "2027-01-02" and not state["pending"]


def test_slip_on_a_page_that_is_gone_again_changes_nothing():
    book, state, *_ = run(web({"anthropic": DEARER}))
    book, state, news, _ = run(web(), book, state, NOW + DAY * 2)
    assert news == [] and not state["pending"] and book["models"] == SEED["models"]


def test_announced_price_is_taken_with_its_day_and_dropped_if_called_off():
    page = PAGES["google"].replace("January 1, 2027", "March 1, 2027").replace("December 31, 2026", "February 28, 2027").replace("$0.75 through", "$1.50 through").replace("$3.75 through", "$7.50 through").replace("$0.075 through", "$0.15 through").replace("$1.50 starting", "$2 starting")
    book, state, *_ = run(web({"google": page}))
    book, state, news, _ = run(web({"google": page}), book, state, NOW + DAY + 1)
    steps = book["models"]["gemini-3.8-flash"]
    assert [s["from"] for s in steps] == [None, "2027-01-01", "2027-03-01"] and steps[-1]["price"][0] == 2
    assert prices.at(steps, "2026-12-31")["price"][0] == 0.75 and prices.at(steps, "2027-02-28")["price"][0] == 1.5
    plain = PAGES["google"]
    book, state, *_ = run(web({"google": plain}), book, state, NOW + 5 * DAY)
    book, state, *_ = run(web({"google": plain}), book, state, NOW + 6 * DAY + 1)
    assert [s["from"] for s in book["models"]["gemini-3.8-flash"]] == [None, "2027-01-01"]


def test_past_prices_stay_when_the_page_forgets_them():
    page = prices.re.sub(r"\$[\d.]+ through December 31, 2026\.(<br ?/?>|\\|\s)*", "", PAGES["google"]).replace(" starting January 1, 2027.", "")
    assert prices.google(page)["gemini-3.8-flash"][0]["price"][0] == 1.5
    book, state, news, _ = run(web({"google": page}))
    assert news == [] and book["models"] == SEED["models"]


def test_new_model_appears():
    page = PAGES["openai"].replace("| gpt-6.3-astra | $8.00", "| gpt-7-nova | $9.00 | $45.00 | $0.45 | $11.25 | $22.50 | $18.00 | $67.50 | $0.90 | $22.50 | $45.00 |\n| gpt-6.3-astra | $8.00", 1)
    book, _, news, _ = run(web({"openai": page}, dev=dev("gpt-7-nova", 9, 0.45, 45, "openai")))
    assert book["models"]["gpt-7-nova"][0]["price"] == [9, 0.45, 11.25, 22.5, 45] and news


def test_model_that_leaves_the_page_keeps_its_price():
    page = "\n".join(x for x in PAGES["anthropic"].splitlines() if "Claude Opus 4.8" not in x)
    book, *_ = run(web({"anthropic": page}))
    assert book["models"]["claude-opus-4-8"] == SEED["models"]["claude-opus-4-8"]


def test_page_that_is_not_understood_changes_nothing_and_is_reported_after_two_days():
    broken = {"anthropic": "<html>Sign in</html>"}
    book, state, news, wrong = run(web(broken))
    assert book["models"] == SEED["models"] and not news and not wrong
    *_, wrong = run(web(broken), book, state, NOW + 2 * DAY + 1)
    assert len(wrong) == 1 and "anthropic" in wrong[0]


def test_both_collections_together_replace_a_page_but_one_alone_does_not():
    one = lite("claude-haiku-5-5", 0.2, 0.02, 1)
    book, _, news, _ = run(web({"anthropic": None}, one))
    assert not news
    book, _, news, _ = run(web({"anthropic": None}, one, dev("claude-haiku-5-5", 0.2, 0.02, 1)))
    e = book["models"]["claude-haiku-5-5"][-1]
    assert e["price"] == [0.2, 0.02, 0.25, 0.4, 1] and e["long"]["price"] == [1, 0.1, 1.25, 2, 5] and e["from"] == "2027-01-02"


def test_collections_never_override_a_page():
    book, _, news, _ = run(web(None, lite("claude-opus-5-6", 1, 0.1, 2), dev("claude-opus-5-6", 1, 0.1, 2)))
    assert not news and book["models"] == SEED["models"]


def test_a_new_seed_corrects_history_and_keeps_later_finds():
    book, state, *_ = run(web({"anthropic": DEARER}, lite("claude-opus-5-6", 6, 0.3, 20)), now=NOW + 3 * DAY)
    seed = json.loads(json.dumps(SEED))
    seed["models"]["claude-opus-5-6"][0]["price"] = [3, 0.2, 5, 8, 20]
    got = prices.merged(seed, book)["claude-opus-5-6"]
    assert [s["price"][0] for s in got] == [3, 6] and got[1]["from"] == "2027-01-05"


def test_surcharge_that_vanishes_needs_a_person():
    page = "\n".join(x for x in PAGES["anthropic"].splitlines() if "over 100,000" not in x)
    agree = lite("claude-haiku-5-5", 0.1, 0.01, 0.5)
    book, state, *_ = run(web({"anthropic": page}, agree))
    book, state, news, wrong = run(web({"anthropic": page}, agree), book, state, NOW + 2 * DAY + 1)
    assert not news and "long" in book["models"]["claude-haiku-5-5"][-1] and len(wrong) == 1


def test_nonsense_is_refused():
    for p in ([0, 0, 0, 0, 1], [1, 2, 1, 1, 1], [1, 0.1, 1, 1, 9999], [1, 0.1, 1, 1], [float("nan"), 0, 1, 1, 1], ["1", 0, 1, 1, 1], [True, 0, 1, 1, 1]):
        assert not prices.sane(p), p
    assert not prices.valid([{"from": "2027-01-01", "price": [1, 0.1, 1, 1, 1]}])
    assert not prices.valid([{"from": None, "price": [1, 0.1, 1, 1, 1]}, {"from": "2027-1-1", "price": [1, 0.1, 1, 1, 1]}])


def test_a_deploy_leaves_the_book_alone():
    """deploy.sh comes from a template: regenerating it must not lose our lines."""
    text = (HERE.parents[1] / "deploy.sh").read_text()
    assert "--exclude prices.json" in text and "prices() {" in text


def test_main_writes_and_mails_once_a_day(tmp_path=None, monkeypatch=None):
    import os, tempfile
    d = Path(tempfile.mkdtemp())
    (d / "seed.json").write_text(json.dumps(SEED))
    os.environ.update(PRICES_OUT=str(d / "web/prices.json"), PRICES_STATE=str(d / "state"), PRICES_SEED=str(d / "seed.json"))
    old = prices.get
    prices.get = web({"anthropic": None})
    try:
        assert prices.main() == 0
        state = json.loads((d / "state/state.json").read_text())
        state["ok"]["anthropic"] -= 3 * DAY
        (d / "state/state.json").write_text(json.dumps(state))
        assert prices.main() == 1 and prices.main() == 0
        assert json.loads((d / "web/prices.json").read_text())["models"] == SEED["models"]
        assert (d / "web/prices.json").stat().st_mode & 0o777 == 0o644
    finally:
        prices.get = old


if __name__ == "__main__":
    for name, test in list(globals().items()):
        if name.startswith("test_"):
            test()
            print("ok", name)
