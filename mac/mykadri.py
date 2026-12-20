"""Read public MyKadri metadata and JSON player configuration, without executing scripts."""
import json
import re
from urllib.parse import urljoin, urlsplit

import requests
from bs4 import BeautifulSoup

DOMAIN = "mykadri.ai"
HOME = f"https://{DOMAIN}/"
EXAMPLE = HOME + "11881-vijenqvesti-visionquest-2.html"
PAGE_HOSTS = {DOMAIN, f"www.{DOMAIN}", "mykadri.tv", "www.mykadri.tv", "mykadri.com", "www.mykadri.com"}
# MyKadri publishes direct video on its own CDN domains and JustFile.
MEDIA_DOMAINS = (DOMAIN, "mykadri.net", "mykadri.tv", "mykadri.com", "mykadricdn.store", "justfile.store")
AGENT = "Mozilla/5.0 KadriTV/1.0"
PLAYER_API = "/engine/plugins/jwp-fields/api/episode.php"


def _checked_page_parts(url):
    parts = urlsplit(str(url).strip())
    if parts.scheme != "https" or parts.hostname not in PAGE_HOSTS or parts.port not in (None, 443) or parts.username is not None:
        raise ValueError("ჩასვი MyKadri-ის HTTPS ბმული.")
    return parts


def page_url(url):
    parts = _checked_page_parts(url)
    return parts._replace(netloc=DOMAIN, path=parts.path or "/").geturl()


def media_url(url):
    parts = urlsplit(str(url).strip())
    host = parts.hostname or ""
    if parts.scheme != "https" or parts.username is not None or parts.port not in (None, 443):
        return None
    if not any(host == d or host.endswith("." + d) for d in MEDIA_DOMAINS):
        return None
    if not re.search(r"\.(m3u8|mp4)(?:$|\?)", parts.path + ("?" + parts.query if parts.query else ""), re.I):
        return None
    return parts.geturl()


def _page_response(client, url, params=None):
    url = page_url(url)
    for _ in range(5):
        response = client.get(url, params=params, headers={"User-Agent": AGENT}, timeout=(8, 25), allow_redirects=False)
        params = None
        if response.is_redirect:
            url = _checked_page_parts(urljoin(url, response.headers["Location"])).geturl()
            continue
        response.raise_for_status()
        if len(response.content) > 4_000_000:
            raise ValueError("გვერდი ზედმეტად დიდია.")
        response.encoding = "utf-8"
        return response
    raise ValueError("MyKadri-ის გადამისამართება ვერ დასრულდა.")


def fetch_page(url, params=None):
    response = _page_response(requests, url, params)
    return response.text, page_url(response.url)


def _movie_languages(client, page, token):
    origin = f"https://{_checked_page_parts(page).netloc}"
    response = client.post(urljoin(page, PLAYER_API), data={"token": token},
                           headers={"X-JWP-Episode": "1", "Origin": origin, "Referer": page},
                           timeout=(8, 15), allow_redirects=False)
    if response.status_code != 200:
        raise requests.RequestException(f"Movie source lookup returned HTTP {response.status_code}")
    if len(response.content) <= 256 * 1024:
        payload = response.json()
        if isinstance(payload, dict) and isinstance(payload.get("languages"), list) and payload["languages"]:
            return payload["languages"]
    raise ValueError("საიტმა ვიდეოს წყარო ვერ მოგვაწოდა. სცადე ხელახლა.")


def fetch_movie(url):
    with requests.Session() as client:
        client.headers["User-Agent"] = AGENT
        page = _page_response(client, url)
        return parse_movie(page.text, page_url(page.url), lambda token: _movie_languages(client, page.url, token))


def parse_movie(html, url, load_languages=None):
    soup = BeautifulSoup(html, "html.parser")
    def text(selector, default=""):
        el = soup.select_one(selector)
        return el.get_text(" ", strip=True) if el else default
    def meta(name):
        el = soup.find("meta", property=name)
        return el.get("content", "") if el else ""
    title = text("h1", meta("og:title").split("|")[0]).replace(" - ქართულად", "").strip()
    entries, seen = [], set()

    def walk(value, season="", episode="", language="ქართული", audio_version=""):
        if isinstance(value, list):
            for item in value:
                walk(item, season, episode, language, audio_version)
        elif isinstance(value, dict):
            label = language if "file" in value else value.get("label", language)
            name = value.get("title", episode)
            source = media_url(value.get("file", ""))
            if source:
                key = (source, season, name, label, audio_version)
                if key not in seen:
                    seen.add(key)
                    entries.append({"id": str(len(entries)), "url": source, "season": str(season),
                                    "episode": name, "language": label, "quality": value.get("label", "ავტომატური"),
                                    "contentType": "application/x-mpegURL" if ".m3u8" in source else "video/mp4"})
                    if audio_version:
                        entries[-1]["audioVersion"] = audio_version
            for key, item in value.items():
                if isinstance(item, (dict, list)):
                    walk(item, key if key.isdigit() else season, name, label, audio_version)

    decoder = json.JSONDecoder()
    movie_token = ""
    playlist_groups = []
    for script in soup.find_all("script"):
        raw = script.string or script.get_text()
        for match in re.finditer(r"\b(movie|playlist|sources)\s*:\s*", raw):
            try:
                config, _ = decoder.raw_decode(raw[match.end():].lstrip())
                if match[1] == "playlist" and isinstance(config, dict):
                    audio = script.find_parent(class_="language-player-panel", attrs={"data-player-id": "dubleaudio"})
                    for key, items in config.items():
                        if isinstance(items, list) and (audio or key.isdigit()):
                            playlist_groups.append(("" if audio else key, items))
                        elif not audio:
                            walk(items)
                    continue
                if not movie_token and match[1] == "movie" and isinstance(config, list) and config:
                    first = config[0]
                    if isinstance(first, dict) and isinstance(first.get("_lazyMovie"), str):
                        movie_token = first["_lazyMovie"]
                walk(config)
            except (ValueError, TypeError):
                continue
    lookup_error = None
    if not entries and movie_token and load_languages is not None:
        try:
            walk(load_languages(movie_token))
        except (requests.RequestException, ValueError) as error:
            lookup_error = error
    loaded = {}
    for season, group in playlist_groups:
        for index, item in enumerate(group, start=1):
            if not isinstance(item, dict):
                continue
            languages = item.get("languages")
            token = item.get("_lazyEpisode")
            token = token if isinstance(token, str) else ""
            if season:
                before = len(entries)
                walk(item, season=season)
                if not token or len(entries) > before:
                    continue
            if not languages and token and load_languages is not None:
                try:
                    if token not in loaded:
                        loaded[token] = load_languages(token)
                    languages = loaded[token]
                except (requests.RequestException, ValueError) as error:
                    loaded[token] = None
                    lookup_error = error
                    continue
            name = str(item.get("title") or "").strip()
            if season:
                walk(languages, season=season, episode=name or f"სერია {index}")
            else:
                walk(languages, audio_version=name or f"ვერსია {index}")
    if not entries and lookup_error is not None:
        raise lookup_error
    if not entries and not (movie_token or playlist_groups):
        for raw in re.findall(r'https?[^\s<>"\']+\.(?:m3u8|mp4)(?:\?[^\s<>"\']*)?', html.replace("\\/", "/")):
            source = media_url(raw)
            if source and source not in seen:
                seen.add(source)
                entries.append({"id": str(len(entries)), "url": source, "season": "", "episode": "",
                                "language": "ქართული", "quality": "ავტომატური",
                                "contentType": "application/x-mpegURL" if ".m3u8" in source else "video/mp4"})
    if not title:
        raise ValueError("ფილმის გვერდი ვერ ამოვიცანი.")
    return {"title": title, "englishTitle": text(".fullstory-title-en"), "description": meta("og:description"),
            "image": meta("og:image"), "url": url, "sources": entries,
            "notice": "" if entries else "ამ გვერდზე პირდაპირი ქართული ვიდეონაკადი ვერ მოიძებნა. გარე ჩაშენებული ფლეერები ჯერ არ არის მხარდაჭერილი."}


def parse_catalog(html, base_url=HOME):
    soup = BeautifulSoup(html, "html.parser")
    result, seen = [], set()
    cards = soup.select("article.poster-card, article.landscape-card") or soup.select("article.hero-slide")
    for card in cards:
        link = card.select_one("a.card-media-link, a.card-info, a[href]")
        url = card.get("data-href") or (link.get("href") if link else "")
        try:
            url = page_url(urljoin(base_url, url))
        except ValueError:
            continue
        if not urlsplit(url).path.endswith(".html") or url in seen:
            continue
        seen.add(url)
        title = card.select_one(".card-primary-title, .hero-logo")
        image = card.select_one("img")
        name = image.get("alt", "") if image else ""
        picture = ""
        for source in card.select("source[srcset]"):
            candidates = source["srcset"].split()
            if candidates:
                picture = candidates[0]
                break
        if not picture and image:
            picture = image.get("data-src", "").strip() or image.get("src", "")
        picture = re.sub(r"(https://image\.tmdb\.org/t/p/)(?:w\d+|original)/", r"\g<1>w342/", picture)
        result.append({"url": url, "title": name or (title.get_text(" ", strip=True) if title else "ფილმი"), "image": picture})
    return result[:60]
