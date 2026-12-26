#!/usr/bin/env python3
"""e-Statの最新市区町村コード一覧とマチイロの自治体一覧を比較し、差分CSVを出力する。

処理内容:
1. e-Stat「市区町村コード検索」から5桁の標準地域コード一覧をCSVで取得する。
2. マチイロの「自治体を探す」ページ (https://machiiro.town/search) を取得し、
   都道府県ごとの自治体リンク (a.muni-chip の data-full-name) から自治体名を取得する。
   マチイロには地方公共団体コードがないため、都道府県名と自治体名で突合する。
   - 政令市の区は、親の政令市がマチイロに掲載されていれば掲載済みとみなす。
   - 都道府県名が付いていない自治体名（例: ひたちなか市、東茨城郡茨城町）にも対応する。
3. 1.の一覧のうち、2.に含まれない自治体の行をCSVで出力する。

必要な外部ライブラリ: requests
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import io
import re
import sys
import unicodedata
import urllib.parse
from collections import defaultdict
from html.parser import HTMLParser
from pathlib import Path

import requests

ESTAT_AREA_CODE_URL = "https://www.e-stat.go.jp/municipalities/cities/areacode"
MACHIIRO_SEARCH_URL = "https://machiiro.town/search"
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
)
CODE5_PATTERN = re.compile(r"^\d{5}$")


def build_estat_csv_url(date: dt.date) -> str:
    """e-Statの市区町村コード検索CSVダウンロードURLを組み立てる。"""
    params: list[tuple[str, str]] = [
        ("date_year", str(date.year)),
        ("date_month", str(date.month)),
        ("date_day", str(date.day)),
        ("prefecture_all", "on"),
    ]
    for i in range(1, 48):
        params.append((f"pf[{i}]", str(i)))
    params.extend([
        ("ht", ""),
        ("city_nm", ""),
        ("city_kd[4]", "4"),
        ("city_kd[5]", "5"),
        ("city_kd[6]", "6"),
        ("city_kd[7]", "7"),
        ("keyword_kd", "code"),
    ])
    for item in (
        "htCode",
        "todoNm",
        "parentCityNm",
        "parentCityKana",
        "selfCityNm",
        "selfCityKana",
        "htCodeSDate",
        "jiyuId",
    ):
        params.append(("item[]", item))
    params.append(("sort[]", "htCode-asc"))
    for choice in (
        "cityType",
        "kasoFlg",
        "htCodeKokujiDate",
        "htCodeKokujiNo",
        "htCodeEDate",
    ):
        params.append(("choices_to_show[]", choice))
    for choice in (
        "kasoFlg",
        "htCodeSDate",
        "htCodeEDate",
        "htCodeKokujiDate",
        "htCodeKokujiNo",
    ):
        params.append(("choices_to_sort[]", choice))
    for value in (
        "htCode-desc",
        "kasoFlg-asc",
        "kasoFlg-desc",
        "htCodeSDate-asc",
        "htCodeSDate-desc",
        "htCodeEDate-asc",
        "htCodeEDate-desc",
        "htCodeKokujiDate-asc",
        "htCodeKokujiDate-desc",
        "htCodeKokujiNo-asc",
        "htCodeKokujiNo-desc",
    ):
        params.append(("choices_to_sort_value[]", value))
    params.extend([
        ("form_id", "city_areacode_form"),
        ("source", "setup"),
        ("page", ""),
        ("file_format", "csv"),
        ("charset", "UTF-8"),
        ("bom", "0"),
        ("op", "download"),
    ])
    return ESTAT_AREA_CODE_URL + "?" + urllib.parse.urlencode(params)


def fetch_bytes(url: str, timeout: int = 60) -> tuple[bytes, str, str]:
    """URLからバイト列を取得する。"""
    response = requests.get(
        url,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "text/csv, text/html, application/octet-stream, */*",
        },
        timeout=timeout,
    )
    response.raise_for_status()
    content_type = response.headers.get("Content-Type", "")
    charset = requests.utils.get_encoding_from_headers(response.headers) or ""
    return response.content, content_type, charset


def decode_text(data: bytes, content_type: str, charset: str) -> str:
    """レスポンスをUnicode文字列へデコードする。"""
    candidates: list[str] = []
    if charset:
        candidates.append(charset)
    if "html" in content_type.lower() or "text" in content_type.lower():
        candidates.extend(["utf-8", "cp932"])
    else:
        candidates.extend(["utf-8-sig", "utf-8", "cp932"])
    for encoding in candidates:
        try:
            if encoding.lower().replace("_", "-") == "utf-8-sig":
                return data.decode("utf-8-sig")
            return data.decode(encoding)
        except (LookupError, UnicodeDecodeError):
            continue
    return data.decode("utf-8", errors="replace")


def normalize_name(value: str | None) -> str:
    """比較用に文字列を正規化する。"""
    if not value:
        return ""
    return unicodedata.normalize("NFC", value).strip()


def fetch_estat_rows(date: dt.date) -> tuple[list[str], list[tuple[str, list[str]]]]:
    """e-Statから標準地域コードCSVを取得し、(ヘッダー, [(5桁コード, 行), ...]) を返す。"""
    url = build_estat_csv_url(date)
    data, content_type, charset = fetch_bytes(url)
    if data.lstrip().startswith(b"<"):
        raise RuntimeError(
            "e-StatからCSVではなくHTMLが返されました "
            f"(Content-Type: {content_type}, date: {date.isoformat()})"
        )
    text = decode_text(data, content_type, "utf-8" if not charset else charset)
    if text.startswith("\ufeff"):
        text = text.lstrip("\ufeff")

    reader = csv.reader(io.StringIO(text, newline=""))
    rows = list(reader)
    if not rows:
        raise RuntimeError("e-StatのCSVが空です")
    header = rows[0]
    code_column = 0
    for index, name in enumerate(header):
        if "標準地域コード" in name or "地域コード" in name:
            code_column = index
            break

    result: list[tuple[str, list[str]]] = []
    seen: set[str] = set()
    for row in rows[1:]:
        if not row or len(row) <= code_column:
            continue
        code = row[code_column].strip()
        if not CODE5_PATTERN.fullmatch(code):
            continue
        if code in seen:
            continue
        seen.add(code)
        result.append((code, row))

    if not result:
        raise RuntimeError("e-StatのCSVに5桁の標準地域コードが見つかりません")
    return header, result


class MachiiroSearchParser(HTMLParser):
    """マチイロの自治体検索ページから都道府県別の自治体名を収集する。"""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self._current_pref: str | None = None
        self._anchor_pref: str | None = None
        self._anchor_full_name: str = ""
        self._anchor_text: list[str] = []
        self.entries: list[tuple[str, str]] = []

    def handle_starttag(
        self, tag: str, attrs: list[tuple[str, str | None]]
    ) -> None:
        attr = {name.lower(): (value or "") for name, value in attrs}
        classes = attr.get("class", "").split()
        if tag == "details" and "pref-details" in classes:
            self._current_pref = normalize_name(attr.get("data-pref", "")) or None
        elif (
            tag == "a"
            and "muni-chip" in classes
            and self._current_pref is not None
        ):
            self._anchor_pref = self._current_pref
            self._anchor_full_name = normalize_name(attr.get("data-full-name", ""))
            self._anchor_text = []

    def handle_data(self, data: str) -> None:
        if self._anchor_pref is not None:
            self._anchor_text.append(data)

    def handle_endtag(self, tag: str) -> None:
        if tag == "a" and self._anchor_pref is not None:
            full_name = self._anchor_full_name or normalize_name(
                "".join(self._anchor_text)
            )
            if full_name:
                self.entries.append((self._anchor_pref, full_name))
            self._anchor_pref = None
            self._anchor_full_name = ""
            self._anchor_text = []
        elif tag == "details":
            self._current_pref = None


def fetch_machiiro_entries() -> tuple[dict[str, set[str]], int]:
    """マチイロの自治体一覧ページから、都道府県ごとの掲載名集合を取得する。"""
    data, content_type, charset = fetch_bytes(MACHIIRO_SEARCH_URL)
    text = decode_text(data, content_type, charset or "utf-8")
    parser = MachiiroSearchParser()
    parser.feed(text)

    by_pref: dict[str, set[str]] = defaultdict(set)
    for pref, full_name in parser.entries:
        by_pref[pref].add(full_name)

    if not by_pref:
        raise RuntimeError("マチイロの自治体一覧から自治体名を取得できませんでした")
    return by_pref, len(parser.entries)


def match_machiiro(
    estat_rows: list[tuple[str, list[str]]],
    machiiro_by_pref: dict[str, set[str]],
) -> tuple[list[tuple[str, list[str]]], int, int]:
    """e-Statの行をマチイロの掲載名と突合し、未掲載行と一致件数を返す。"""
    missing: list[tuple[str, list[str]]] = []
    direct_matched = 0
    ward_covered = 0

    for code, row in estat_rows:
        def cell(index: int) -> str:
            return normalize_name(row[index]) if index < len(row) else ""

        pref = cell(1)
        parent = cell(2)
        city = cell(4)
        names = machiiro_by_pref.get(pref, set())

        direct_candidates: list[str] = []
        if city:
            # 市区町村名のみ（例: 北海道函館市）と、都道府県名なしの表記（例: ひたちなか市）
            direct_candidates.extend([pref + city, city])
        if parent and city:
            # 政令市の区（例: 大阪府大阪市都島区）と、郡名付きの表記（例: 東茨城郡茨城町）
            direct_candidates.extend([pref + parent + city, parent + city])
        if not city and parent:
            # 政令市本体は「政令市･郡･支庁･振興局等」欄に市名が入る
            direct_candidates.extend([pref + parent, parent])

        if any(candidate in names for candidate in direct_candidates):
            direct_matched += 1
            continue

        # 政令市の区は、親市がマチイロに掲載されていれば掲載済みとみなす
        if (
            parent
            and city
            and city.endswith("区")
            and (pref + parent in names or parent in names)
        ):
            ward_covered += 1
            continue

        missing.append((code, row))

    return missing, direct_matched, ward_covered


def format_summary_row(row: list[str]) -> str:
    """標準出力向けの簡潔な行表示を作る。"""
    def at(index: int) -> str:
        return row[index].strip() if index < len(row) else ""

    code = at(0)
    prefecture = at(1)
    parent = at(2)
    parent_kana = at(3)
    city = at(4)
    city_kana = at(5)
    parts = [code, prefecture]
    if parent:
        parts.append(parent)
    if city:
        parts.append(city)
    kana = city_kana if city else parent_kana
    if kana:
        parts.append(f"({kana})")
    return " ".join(parts)


def main(argv: list[str] | None = None) -> int:
    script_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(
        description="e-Statの自治体コード一覧からマチイロ未掲載の自治体を抽出する"
    )
    parser.add_argument(
        "--date",
        type=dt.date.fromisoformat,
        default=dt.date.today(),
        help="e-Statの基準日 (YYYY-MM-DD)。省略時は今日",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=script_dir / "non_machiiro_municipalities.csv",
        help="出力CSVパス (既定: tools/non_machiiro_municipalities.csv)",
    )
    args = parser.parse_args(argv)

    print(f"e-Stat基準日: {args.date.isoformat()}", flush=True)
    header, estat_rows = fetch_estat_rows(args.date)
    machiiro_by_pref, machiiro_entry_count = fetch_machiiro_entries()
    missing, direct_matched, ward_covered = match_machiiro(
        estat_rows, machiiro_by_pref
    )

    output: Path = args.output
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8-sig", newline="") as fp:
        writer = csv.writer(fp, lineterminator="\n")
        writer.writerow(header)
        for _, row in missing:
            writer.writerow(row)

    print(f"e-Stat標準地域コード: {len(estat_rows)}件")
    print(f"マチイロ掲載リンク: {machiiro_entry_count}件")
    print(f"  自治体名で一致: {direct_matched}件")
    print(f"  政令市の区（親市掲載）: {ward_covered}件")
    print(f"マチイロに含まれない自治体: {len(missing)}件")
    print(f"出力CSV: {output}")
    print()
    for _, row in missing:
        print(format_summary_row(row))
    return 0


if __name__ == "__main__":
    sys.exit(main())
