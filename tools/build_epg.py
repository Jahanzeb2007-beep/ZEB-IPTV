#!/usr/bin/env python3
"""Daily EPG builder (runs in GitHub Actions). Python standard library only.

Downloads every Pakistani / Indian guide source listed below, keeps what works,
merges them into ONE xmltv file per country and writes:
    out/epg_pk.xml.gz   out/epg_in.xml.gz   out/report.txt
A dead or slow source is skipped, never fatal. Read out/report.txt (or the
workflow log) to see which sources worked.
"""
import gzip, io, sys, time, pathlib, urllib.request
import xml.etree.ElementTree as ET
from datetime import datetime, timezone, timedelta

UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
OUT = pathlib.Path(__file__).resolve().parent.parent / "out"

# (url, keep_only_suffix)  suffix None = take every channel of that file,
# suffix ".pk" = from a big multi-country file keep only channel ids ending in .pk
PK_SOURCES = [
    ("https://epgshare01.online/epgshare01/epg_ripper_PK1.xml.gz", None),
    ("https://epgshare01.online/epgshare01/epg_ripper_PK2.xml.gz", None),
    ("https://epgshare01.online/epgshare01/epg_ripper_ALL_SOURCES1.xml.gz", ".pk"),
    ("https://epgshare01.online/epgshare01/epg_ripper_DUMMY_CHANNELS.xml.gz", ".pk"),
    ("https://iptv-org.github.io/epg/guides/pk/tvguide.pk.epg.xml", None),
    ("https://iptv-org.github.io/epg/guides/pk/dishtv.pk.epg.xml", None),
    ("https://iptv-org.github.io/epg/guides/pk/pakistantv.epg.xml", None),
    ("https://www.open-epg.com/files/pakistan1.xml.gz", None),
    ("https://www.open-epg.com/files/pakistan2.xml.gz", None),
    ("https://raw.githubusercontent.com/iptv-org/epg/master/guides/pk.xml", None),
    ("https://raw.githubusercontent.com/dp247/Freeview-EPG/master/epg.xml", ".pk"),
    ("https://raw.githubusercontent.com/BuddyChewChew/EPG/main/epg.xml.gz", ".pk"),
    ("https://raw.githubusercontent.com/azharafridi/pakistan-epg/main/epg.xml", None),
]
IN_SOURCES = [
    ("https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz", None),
    ("https://epgshare01.online/epgshare01/epg_ripper_IN1.xml.gz", None),
    ("https://epgshare01.online/epgshare01/epg_ripper_ALL_SOURCES1.xml.gz", ".in"),
    ("https://www.open-epg.com/files/india1.xml.gz", None),
    ("https://www.open-epg.com/files/india2.xml.gz", None),
]
# Extra countries for the "World" guide. (country file suffix, epgshare01 file names to try)
WORLD = {
    ".us": ["US2", "US_LOCALS1", "US_SPORTS1"], ".uk": ["UK1"], ".gb": ["UK1"], ".ca": ["CA2"], ".au": ["AU1"],
    ".ae": ["AE1"], ".sa": ["SA1"], ".tr": ["TR1"], ".bd": ["BD1"], ".lk": ["LK1"], ".np": ["NP1"],
    ".qa": ["QA1"], ".de": ["DE1"], ".fr": ["FR1"], ".es": ["ES1"], ".it": ["IT1"], ".br": ["BR1"],
    ".mx": ["MX1"], ".id": ["ID1"], ".my": ["MY1"], ".ng": ["NG1"], ".za": ["ZA1"], ".eg": ["EG1"],
}
# Ready-made world guides (EPGTalk, updated daily by its owner): Free-TV list (1100+ channels), UK and US.
EXTRA_WORLD = [
    ("https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/FreeTV_guide.xml.gz", None),
    ("https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/UK_lite.xml.gz", None),
    ("https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/US_lite.xml.gz", None),
    ("https://epgtalk.com/FreeTV_guide.xml.gz", None),
]
KEEP_BACK = timedelta(hours=26)    # yesterday (catch-up guide)
KEEP_AHEAD = timedelta(days=4)


def discover(cc_suffix, limit=40):
    """Guide files that iptv-org itself lists for this country (api guides.json). New sources appear by themselves."""
    import json
    try:
        data = json.loads(fetch("https://iptv-org.github.io/api/guides.json"))
    except Exception as e:
        return [], f"guides.json failed ({type(e).__name__})"
    urls = []
    for g in data:
        if not (g.get("channel") or "").lower().endswith(cc_suffix):
            continue
        for src in g.get("sources") or []:
            u = src.get("url")
            if u and u not in urls:
                urls.append(u)
    return [(u, cc_suffix) for u in urls[:limit]], f"guides.json gave {len(urls)} sources"


MAX_BYTES = 120 * 1024 * 1024


def fetch(url, headers=None):
    h = {"User-Agent": UA, "Accept-Encoding": "identity"}
    h.update(headers or {})
    req = urllib.request.Request(url, headers=h)
    with urllib.request.urlopen(req, timeout=120) as r:
        data = r.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise ValueError("file too big")
    if data[:2] == b"\x1f\x8b":
        data = gzip.decompress(data)
    return data


# ---- search GitHub and GitLab for other people's guide files (always more options) ----------------
GOOD_NAME = ("epg", "guide", "xmltv", "pakistan", "pk")
SEARCH_TERMS = ["epg pakistan", "xmltv pakistan", "pakistan tv guide xml", "iptv epg pk"]


def _json(url, headers=None):
    import json
    return json.loads(fetch(url, headers))


def discover_github(report, max_repos=12, files_per_repo=4):
    import os, urllib.parse
    hd = {"Accept": "application/vnd.github+json"}
    if os.environ.get("GITHUB_TOKEN"):
        hd["Authorization"] = "Bearer " + os.environ["GITHUB_TOKEN"]
    repos = {}
    for term in SEARCH_TERMS:
        try:
            r = _json("https://api.github.com/search/repositories?sort=updated&per_page=8&q="
                      + urllib.parse.quote(term), hd)
            for it in r.get("items", []):
                if not it.get("archived"):
                    repos.setdefault(it["full_name"], it.get("default_branch", "main"))
        except Exception as e:
            report.append(f"[github-search] '{term}' failed ({type(e).__name__})")
    found = []
    for full, branch in list(repos.items())[:max_repos]:
        try:
            tree = _json(f"https://api.github.com/repos/{full}/git/trees/{branch}?recursive=1", hd)
            n = 0
            for t in tree.get("tree", []):
                path = t.get("path", "")
                low = path.lower()
                if t.get("type") == "blob" and low.endswith((".xml", ".xml.gz")) \
                        and any(g in low for g in GOOD_NAME) and t.get("size", 0) < 80_000_000:
                    found.append((f"https://raw.githubusercontent.com/{full}/{branch}/{urllib.parse.quote(path)}", ".pk"))
                    n += 1
                    if n >= files_per_repo:
                        break
        except Exception as e:
            report.append(f"[github] {full} skipped ({type(e).__name__})")
    report.append(f"[github-search] {len(repos)} repos, {len(found)} candidate guide files")
    return found


def discover_gitlab(report, max_repos=10, files_per_repo=4):
    import urllib.parse
    projects = {}
    for term in SEARCH_TERMS[:3]:
        try:
            r = _json("https://gitlab.com/api/v4/projects?order_by=last_activity_at&per_page=8&search="
                      + urllib.parse.quote(term))
            for p in r:
                projects.setdefault(p["id"], p.get("default_branch") or "main")
        except Exception as e:
            report.append(f"[gitlab-search] '{term}' failed ({type(e).__name__})")
    found = []
    for pid, branch in list(projects.items())[:max_repos]:
        try:
            tree = _json(f"https://gitlab.com/api/v4/projects/{pid}/repository/tree?recursive=true&per_page=100&ref={branch}")
            n = 0
            for t in tree:
                path = t.get("path", "")
                low = path.lower()
                if t.get("type") == "blob" and low.endswith((".xml", ".xml.gz")) and any(g in low for g in GOOD_NAME):
                    found.append((f"https://gitlab.com/api/v4/projects/{pid}/repository/files/"
                                  f"{urllib.parse.quote(path, safe='')}/raw?ref={branch}", ".pk"))
                    n += 1
                    if n >= files_per_repo:
                        break
        except Exception as e:
            report.append(f"[gitlab] project {pid} skipped ({type(e).__name__})")
    report.append(f"[gitlab-search] {len(projects)} projects, {len(found)} candidate guide files")
    return found


def ptime(s):
    try:
        s = s.strip()
        dt = datetime.strptime(s[:14], "%Y%m%d%H%M%S")
        off = s[14:].strip()
        if len(off) >= 5 and off[0] in "+-":
            d = timedelta(hours=int(off[1:3]), minutes=int(off[3:5]))
            dt = dt - d if off[0] == "+" else dt + d
        return dt.replace(tzinfo=timezone.utc)
    except Exception:
        return None


def build(name, sources, report):
    now = datetime.now(timezone.utc)
    lo, hi = now - KEEP_BACK, now + KEEP_AHEAD
    channels = {}     # id -> element
    progs = {}        # (channel,start) -> element
    for url, suffix in sources:
        t0 = time.time()
        try:
            root = ET.fromstring(fetch(url))
        except Exception as e:
            report.append(f"[{name}] FAIL  {url}  ({type(e).__name__}: {str(e)[:80]})")
            continue
        ids, nch, npr = set(), 0, 0
        for ch in root.iter("channel"):
            cid = ch.get("id") or ""
            if suffix and not cid.lower().endswith(suffix):
                continue
            ids.add(cid)
            if cid not in channels:
                channels[cid] = ch
                nch += 1
            else:  # add extra display-names from this source
                have = {(d.text or "").strip().lower() for d in channels[cid].findall("display-name")}
                for d in ch.findall("display-name"):
                    if (d.text or "").strip().lower() not in have:
                        channels[cid].append(d)
        for p in root.iter("programme"):
            cid = p.get("channel")
            if cid not in ids:
                continue
            st, sp = ptime(p.get("start", "")), ptime(p.get("stop", ""))
            if not st or (sp and sp < lo) or st > hi:
                continue
            key = (cid, st)
            if key not in progs:
                progs[key] = p
                npr += 1
        report.append(f"[{name}] OK    {url}  +{nch} channels, +{npr} programmes, {time.time()-t0:.0f}s")
    tv = ET.Element("tv", {"generator-info-name": "zeb-iptv-epg-builder"})
    for ch in channels.values():
        tv.append(ch)
    for k in sorted(progs, key=lambda x: (x[0], x[1])):
        tv.append(progs[k])
    if not channels:
        report.append(f"[{name}] nothing worked, no file written")
        return False
    buf = io.BytesIO()
    ET.ElementTree(tv).write(buf, encoding="utf-8", xml_declaration=True)
    with gzip.open(OUT / f"epg_{name}.xml.gz", "wb", compresslevel=9) as f:
        f.write(buf.getvalue())
    report.append(f"[{name}] TOTAL {len(channels)} channels, {len(progs)} programmes")
    return True


def build_world(report):
    """One more file with many countries (short window, so it stays small enough for a phone)."""
    global KEEP_BACK, KEEP_AHEAD
    saved = (KEEP_BACK, KEEP_AHEAD)
    KEEP_BACK, KEEP_AHEAD = timedelta(hours=3), timedelta(hours=36)
    sources = []
    for suffix, names in WORLD.items():
        for n in names:
            sources.append((f"https://epgshare01.online/epgshare01/epg_ripper_{n}.xml.gz", None))
        extra, msg = discover(suffix, limit=6)
        report.append(f"[world{suffix}] {msg}")
        sources += extra
    sources += EXTRA_WORLD
    seen, uniq = set(), []
    for u, f in sources:
        if u not in seen:
            seen.add(u)
            uniq.append((u, f))
    try:
        return build("world", uniq, report)
    finally:
        KEEP_BACK, KEEP_AHEAD = saved


def main():
    OUT.mkdir(exist_ok=True)
    report = []
    extra_pk, m1 = discover(".pk")
    extra_in, m2 = discover(".in")
    report.append(f"[pk] {m1}")
    report.append(f"[in] {m2}")
    known = {u for u, _ in PK_SOURCES}
    extra_pk = [x for x in extra_pk if x[0] not in known]
    known |= {u for u, _ in extra_pk}
    try:
        for x in discover_github(report) + discover_gitlab(report):
            if x[0] not in known:
                known.add(x[0])
                extra_pk.append(x)
    except Exception as e:
        report.append(f"[search] stopped ({type(e).__name__})")
    ok_pk = build("pk", PK_SOURCES + extra_pk, report)
    known = set()
    known |= {u for u, _ in IN_SOURCES}
    ok_in = build("in", IN_SOURCES + [x for x in extra_in if x[0] not in known], report)
    try:
        build_world(report)
    except Exception as e:
        report.append(f"[world] stopped ({type(e).__name__})")
    text = "\n".join(report)
    print(text)
    (OUT / "report.txt").write_text(text + "\n", encoding="utf-8")
    if not (ok_pk or ok_in):
        sys.exit(1)


if __name__ == "__main__":
    main()
