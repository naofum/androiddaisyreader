#!/usr/bin/env python3
"""e-Statの最新市区町村コード一覧とマイ広報紙の自治体一覧を比較し、差分CSVを出力する。

処理内容:
1. e-Stat「市区町村コード検索」から5桁の標準地域コード一覧をCSVで取得する。
2. マイ広報紙の自治体一覧ページ (https://mykoho.jp/lg) のリンクから
   https://mykoho.jp/lg/{6桁の地方公共団体コード}/{マイ広報紙コード}
   に該当する自治体コードを取得する（6桁の末尾チェックディジットは無視）。
3. 1.の一覧のうち、2.に含まれない5桁コードの行をCSVで出力する。

必要な外部ライブラリ: requests
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import io
import re
import sys
import urllib.parse
from html.parser import HTMLParser
from pathlib import Path

import requests

ESTAT_AREA_CODE_URL = "https://www.e-stat.go.jp/municipalities/cities/areacode"
MYKOHO_LIST_URL = "https://mykoho.jp/lg"
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
)
CODE5_PATTERN = re.compile(r"^\d{5}$")
CODE6_PATTERN = re.compile(r"^\d{6}$")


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


class AnchorHrefParser(HTMLParser):
    """aタグのhref属性を収集するHTMLパーサー。"""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.hrefs: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag.lower() != "a":
            return
        for name, value in attrs:
            if name.lower() == "href" and value:
                self.hrefs.append(value)
                break

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        self.handle_starttag(tag, attrs)


def fetch_mykoho_code5_set() -> tuple[set[str], set[tuple[str, str]]]:
    """マイ広報紙の自治体一覧ページから5桁コードの集合と元リンクを取得する。"""
    data, content_type, charset = fetch_bytes(MYKOHO_LIST_URL)
    text = decode_text(data, content_type, charset or "utf-8")
    parser = AnchorHrefParser()
    parser.feed(text)

    code5_set: set[str] = set()
    links: set[tuple[str, str]] = set()
    for href in parser.hrefs:
        absolute = urllib.parse.urljoin(MYKOHO_LIST_URL + "/", href.strip())
        parsed = urllib.parse.urlsplit(absolute)
        if parsed.scheme != "https" or parsed.netloc.lower() != "mykoho.jp":
            continue
        segments = [segment for segment in parsed.path.split("/") if segment]
        if len(segments) < 3 or segments[0] != "lg":
            continue
        code6, mykoho_code = segments[1], segments[2]
        if not CODE6_PATTERN.fullmatch(code6) or not mykoho_code:
            continue
        links.add((code6, mykoho_code))
        # 6桁の末尾1桁はチェックディジットなので、先頭5桁で比較する
        code5_set.add(code6[:5])

    if not code5_set:
        raise RuntimeError("マイ広報紙の自治体コードを取得できませんでした")
    return code5_set, links


def format_summary_row(row: list[str], code_column: int) -> str:
    """標準出力向けの簡潔な行表示を作る。"""
    def at(index: int) -> str:
        return row[index].strip() if index < len(row) else ""

    code = at(code_column)
    prefecture = at(1)
    parent = at(2)
    city = at(4)
    kana = at(5)
    parts = [code, prefecture]
    if parent:
        parts.append(parent)
    if city:
        parts.append(city)
    if kana:
        parts.append(f"({kana})")
    return " ".join(parts)


def main(argv: list[str] | None = None) -> int:
    script_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(
        description="e-Statの自治体コード一覧からマイ広報紙未掲載の自治体を抽出する"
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
        default=script_dir / "non_mykoho_municipalities.csv",
        help="出力CSVパス (既定: tools/non_mykoho_municipalities.csv)",
    )
    args = parser.parse_args(argv)

    print(f"e-Stat基準日: {args.date.isoformat()}", flush=True)
    header, estat_rows = fetch_estat_rows(args.date)
    mykoho_code5, mykoho_links = fetch_mykoho_code5_set()

    code_column = 0
    for index, name in enumerate(header):
        if "標準地域コード" in name or "地域コード" in name:
            code_column = index
            break

    missing = [(code, row) for code, row in estat_rows if code not in mykoho_code5]

    output: Path = args.output
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8-sig", newline="") as fp:
        writer = csv.writer(fp, lineterminator="\n")
        writer.writerow(header)
        for _, row in missing:
            writer.writerow(row)

    print(f"e-Stat標準地域コード: {len(estat_rows)}件")
    print(f"マイ広報紙ユニーク5桁コード: {len(mykoho_code5)}件"
          f"（リンク {len(mykoho_links)}件）")
    print(f"マイ広報紙に含まれない自治体: {len(missing)}件")
    print(f"出力CSV: {output}")
    print()
    for _, row in missing:
        print(format_summary_row(row, code_column))
    return 0


if __name__ == "__main__":
    sys.exit(main())
