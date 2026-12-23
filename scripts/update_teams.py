#!/usr/bin/env python3
"""Rewrites app/src/main/res/raw/football_teams.txt from ESPN. Run once a season (teams go up and down)."""
import json
import pathlib
import re
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "app/src/main/java/com/horigin/app/sources/FootballSource.kt"
OUT = ROOT / "app/src/main/res/raw/football_teams.txt"

lines = []
for slug in re.findall(r'League\("([^"]+)"', SOURCE.read_text()):
    url = f"https://site.web.api.espn.com/apis/site/v2/sports/soccer/{slug}/teams"
    with urllib.request.urlopen(url, timeout=20) as answer:
        rows = json.load(answer)["sports"][0]["leagues"][0]["teams"]
    teams = sorted((t["team"] for t in rows), key=lambda t: t["displayName"])
    assert len(teams) >= 8, f"{slug}: only {len(teams)} teams"
    lines.append("#" + slug)
    for t in teams:
        abbr = t.get("abbreviation") or re.sub(r"\s", "", t["displayName"])[:3].upper()
        lines.append(f'{t["id"]}|{abbr}|{t["displayName"]}')
OUT.write_text("\n".join(lines) + "\n")
print(len(lines), "lines", OUT.stat().st_size, "bytes")
