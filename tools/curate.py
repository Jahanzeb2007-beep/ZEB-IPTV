#!/usr/bin/env python3
"""Channel list builder + checker (runs in GitHub Actions every 12 h). Standard library only.

For each country (pk, in, us) it gathers channels from SEVERAL independent places:
  1. iptv-org API (channels.json + streams.json + feeds + logos + blocklist)  -> proper tvg-id, logo, category
  2. iptv-org ready-made country playlist (countries/xx.m3u)
  3. community mirrors (my-curated-iptv, Free-TV) for pk / in / us
  4. the previous result (playlists/xx.m3u) -> a channel is NOT thrown away the first time it fails
Every stream is tested. Rules:
  * alive now                                    -> keep
  * was alive before and failed < MAX_FAILS runs -> keep (a temporary outage must not delete it)
  * labelled Geo-blocked by iptv-org              -> keep untested (the cloud server is in the USA, so a
                                                    Pakistan-only stream always looks dead from here)
  * new and dead                                  -> skip
If every source is down, the old file is left untouched. Output: playlists/<cc>.m3u,
playlists/state.json (fail counters), playlists/status.json (what worked today).
"""
import concurrent.futures as cf
import json
import pathlib
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://iptv-org.github.io/api"
IPTV = "https://iptv-org.github.io/iptv/countries"
MIRRORS = {
    "pk": ["https://raw.githubusercontent.com/Rayyan98/my-curated-iptv/refs/heads/main/real_data/main_working.m3u"],
    "in": ["https://raw.githubusercontent.com/Rayyan98/my-curated-iptv/refs/heads/main/real_data/extended_working.m3u"],
    "us": ["https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8"],
}
COUNTRIES = {"pk": "PK", "in": "IN", "us": "US"}
# Worldwide lists by category (v1.8): output playlists/kids.m3u and playlists/movies.m3u.
# name -> (iptv-org category ids used with the API, ready-made category playlists)
CATEGORIES = {
    "kids": (["kids", "animation", "family"], ["kids", "animation", "family"]),
    "movies": (["movies", "classic"], ["movies", "classic"]),
}
# Countries listed first inside a category list (the owner lives in Pakistan)
FIRST_COUNTRIES = ["PK", "IN", "US", "GB", "CA", "AE", "SA", "TR", "BD"]
MAX_CATEGORY_ITEMS = 700
MAX_FAILS = 6            # 6 runs x 12 h = 3 days of grace for a stream that worked before
UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
OUT = pathlib.Path(__file__).resolve().parent.parent / "playlists"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def fetch_text(url, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", "replace")


def fetch_json(name):
    return json.loads(fetch_text(f"{API}/{name}.json", timeout=120))


def parse_m3u(text):
    """-> list of dict(extinf, url, opts[list of '#EXTVLCOPT...' lines])"""
    items, extinf, opts = [], None, []
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("#EXTINF"):
            extinf, opts = line, []
        elif line.startswith("#EXTVLCOPT"):
            opts.append(line)
        elif line and not line.startswith("#") and extinf:
            items.append({"extinf": extinf, "url": line, "opts": opts, "geo": False})
            extinf, opts = None, []
    return items


def q(s):
    return (s or "").replace('"', "'").replace(",", " ").strip()


def from_api(cc, cats=None):
    """Build items from the iptv-org API: one country (cc) or every country of some categories (cats)."""
    channels = fetch_json("channels")
    streams = fetch_json("streams")
    try:
        feeds = {(f["channel"], f["id"]): f for f in fetch_json("feeds")}
    except Exception:
        feeds = {}
    try:
        logos = {}
        for l in fetch_json("logos"):
            if l.get("in_use", True):
                logos.setdefault(l["channel"], l["url"])
    except Exception:
        logos = {}
    try:
        blocked = {b["channel"] for b in fetch_json("blocklist")}
    except Exception:
        blocked = set()
    today = time.strftime("%Y-%m-%d")
    ch = {}
    for c in channels:
        if (cc and c.get("country") != cc) or c.get("is_nsfw") or c["id"] in blocked:
            continue
        if cats and not (set(c.get("categories") or []) & set(cats)):
            continue
        if c.get("closed") and c["closed"] <= today:
            continue
        ch[c["id"]] = c
    items = []
    for s in streams:
        c = ch.get(s.get("channel"))
        if not c or not s.get("url"):
            continue
        feed = s.get("feed")
        tvg = c["id"] + (f"@{feed}" if feed else "")
        cat = ";".join(x.capitalize() for x in c.get("categories") or []) or "General"
        name = q(s.get("title") or c["name"])
        q_ = s.get("quality")
        extinf = (f'#EXTINF:-1 tvg-id="{tvg}" tvg-logo="{logos.get(c["id"], "")}" '
                  f'group-title="{q(cat)}",{name}' + (f" ({q_})" if q_ and q_ not in name else ""))
        opts = []
        if s.get("referrer"):
            opts.append(f"#EXTVLCOPT:http-referrer={s['referrer']}")
        if s.get("user_agent"):
            opts.append(f"#EXTVLCOPT:http-user-agent={s['user_agent']}")
        items.append({"extinf": extinf, "url": s["url"], "opts": opts,
                      "geo": "Geo-blocked" in (s.get("labels") or []), "cc": c.get("country", "")})
    if cats:
        rank = {k: i for i, k in enumerate(FIRST_COUNTRIES)}
        items.sort(key=lambda it: rank.get(it.get("cc", ""), 99))
    return items


def header_of(item):
    h = {"User-Agent": UA}
    for o in item["opts"]:
        if o.startswith("#EXTVLCOPT:http-referrer="):
            h["Referer"] = o.split("=", 1)[1]
        elif o.startswith("#EXTVLCOPT:http-user-agent="):
            h["User-Agent"] = o.split("=", 1)[1]
    return h


def alive(item):
    url = item["url"]
    if not url.startswith(("http://", "https://")):
        return False
    opener = urllib.request.build_opener(NoRedirect)
    cur = url
    for _ in range(5):
        hd = header_of(item)
        hd["Range"] = "bytes=0-2047"
        try:
            r = opener.open(urllib.request.Request(cur, headers=hd), timeout=7)
        except urllib.error.HTTPError as e:
            if e.code in (301, 302, 303, 307, 308) and e.headers.get("Location"):
                cur = urllib.parse.urljoin(cur, e.headers["Location"])
                continue
            return False
        except Exception:
            return False
        try:
            ctype = (r.headers.get("Content-Type") or "").lower()
            head = r.read(512)
        except Exception:
            return False
        if not head:
            return False
        is_pl = head.lstrip().startswith(b"#EXTM3U")
        if "text/html" in ctype and not is_pl:
            return False
        if cur.split("?")[0].lower().endswith(".m3u8") and not is_pl:
            return False
        return True
    return False


def gather(name, cc, status, cats=None, playlists=None):
    """Collect items from every source; one failing source never stops the others."""
    items, seen = [], set()

    def add(src, new):
        n = 0
        for it in new:
            if it["url"] not in seen:
                seen.add(it["url"])
                items.append(it)
                n += 1
        status[name]["sources"][src] = {"ok": True, "items": len(new), "new": n}

    def run(src, fn):
        try:
            add(src, fn())
        except Exception as e:
            status[name]["sources"][src] = {"ok": False, "error": f"{type(e).__name__}: {str(e)[:80]}"}
            print(f"[{name}] source failed: {src} ({e})", file=sys.stderr)

    run("iptv-org-api", lambda: from_api(cc, cats))                          # best data first
    if playlists:                                                            # category playlists
        for pl in playlists:
            run(f"iptv-org-category-{pl}", lambda pl=pl: parse_m3u(fetch_text(f"https://iptv-org.github.io/iptv/categories/{pl}.m3u")))
    else:
        run("iptv-org-playlist", lambda: parse_m3u(fetch_text(f"{IPTV}/{name}.m3u")))
    for i, u in enumerate(MIRRORS.get(name, [])):
        run(f"mirror{i + 1}", lambda u=u: parse_m3u(fetch_text(u)))
    old = OUT / f"{name}.m3u"
    if old.exists():                                                         # last good copy
        run("previous-result", lambda: parse_m3u(old.read_text(encoding="utf-8")))
    return items


def main():
    OUT.mkdir(exist_ok=True)
    sp = OUT / "state.json"
    try:
        state = json.loads(sp.read_text())
    except Exception:
        state = {}
    status = {"time": time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime())}
    jobs = [(n, c, None, None) for n, c in COUNTRIES.items()] + \
           [(n, None, cats, pls) for n, (cats, pls) in CATEGORIES.items()]
    for name, cc, cats, pls in jobs:
        status[name] = {"sources": {}}
        items = gather(name, cc, status, cats, pls)
        if cats and len(items) > MAX_CATEGORY_ITEMS:
            items = items[:MAX_CATEGORY_ITEMS]   # country-priority order, so PK / IN / US stay
        if not items or not [k for k, v in status[name]["sources"].items() if v["ok"] and k != "previous-result" and v["items"]]:
            print(f"[{name}] no fresh source worked, keeping old file", file=sys.stderr)
            status[name]["result"] = "kept old file"
            continue
        test = [it for it in items if not it["geo"]]
        with cf.ThreadPoolExecutor(max_workers=64) as pool:
            res = dict(zip((it["url"] for it in test), pool.map(alive, test)))
        good, kept_grace, kept_geo = [], 0, 0
        for it in items:
            u = it["url"]
            st = state.get(u, {"fails": 0, "ok": False})
            if it["geo"]:
                good.append(it); kept_geo += 1
                continue
            if res.get(u):
                st = {"fails": 0, "ok": True}
                good.append(it)
            else:
                st["fails"] = st.get("fails", 0) + 1
                if st.get("ok") and st["fails"] < MAX_FAILS:
                    good.append(it); kept_grace += 1
            state[u] = st
        if not good:
            status[name]["result"] = "nothing alive, kept old file"
            print(f"[{name}] nothing alive, keeping old file", file=sys.stderr)
            continue
        with open(OUT / f"{name}.m3u", "w", encoding="utf-8") as f:
            f.write("#EXTM3U\n")
            for it in good:
                f.write(it["extinf"] + "\n")
                for o in it["opts"]:
                    f.write(o + "\n")
                f.write(it["url"] + "\n")
        status[name].update({"result": "written", "channels": len(good), "candidates": len(items),
                             "kept_by_grace": kept_grace, "kept_geo_blocked": kept_geo})
        print(f"[{name}] {len(good)} kept of {len(items)} (grace {kept_grace}, geo {kept_geo})")
    # keep the counter file small
    if len(state) > 20000:
        state = {u: s for u, s in state.items() if s.get("ok")}
    sp.write_text(json.dumps(state, separators=(",", ":")))
    (OUT / "status.json").write_text(json.dumps(status, indent=1))


if __name__ == "__main__":
    main()
