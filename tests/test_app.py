import json
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "mac"))
from mykadri import parse_movie, parse_catalog, page_url, media_url, fetch_page, EXAMPLE
from casting import CastManager
import server

FIXTURES = Path(__file__).parent / "fixtures"


class ParserTest(unittest.TestCase):
    def test_abc_murders_resolves_each_georgian_episode_in_order(self):
        html = (FIXTURES / "abc-murders.html").read_text()
        def load(token):
            return [{"label": "ქართული", "sources": [{"type": "hls", "file":
                    f"https://storage.mykadricdn.store/fixture/{token}.m3u8?sid=fixture"}]}]
        loader = Mock(side_effect=load)
        sources = parse_movie(html, EXAMPLE, loader)["sources"]
        tokens = ["abc-one", "abc-two", "abc-three"]
        self.assertEqual([call.args[0] for call in loader.call_args_list], tokens)
        self.assertEqual(len(sources), 3)
        for i, source in enumerate(sources):
            self.assertEqual((source["id"], source["season"], source["episode"], source["language"]),
                             (str(i), "1", f"სერია {i + 1}", "ქართული"))
            self.assertEqual(source["url"], load(tokens[i])[0]["sources"][0]["file"])
            self.assertEqual(source["contentType"], "application/x-mpegURL")
            self.assertNotIn("audioVersion", source)

    def test_mixed_seasons_skip_failed_lookup_and_reuse_repeated_token(self):
        html = """<h1>სერიალი</h1><script>playlist: {
            "1":[{"title":"სერია 1","_lazyEpisode":"offline"},
                 {"title":"სერია 2","languages":[{"sources":[{"file":"https://cdn.mykadri.net/two.mp4"}]}]},
                 {"title":"სერია 3","sources":[],"_lazyEpisode":"shared"}],
            "2":[{"_lazyEpisode":"shared"}]}</script>"""
        loader = Mock(side_effect=[ValueError("offline"), [{"sources": [{"file": "https://cdn.mykadri.net/ok.m3u8"}]}]])
        sources = parse_movie(html, EXAMPLE, loader)["sources"]
        self.assertEqual(loader.call_count, 2)
        self.assertEqual([(s["season"], s["episode"]) for s in sources],
                         [("1", "სერია 2"), ("1", "სერია 3"), ("2", "სერია 1")])

    def test_episodes_never_fall_back_to_untrusted_sources_or_trailers(self):
        html = (FIXTURES / "abc-murders.html").read_text() + '<video src="https://cdn.mykadri.net/trailer.mp4"></video>'
        invalid = [{"sources": [{"file": "https://example.test/invalid.m3u8"}]}]
        self.assertEqual(parse_movie(html, EXAMPLE, lambda token: invalid)["sources"], [])
        with self.assertRaisesRegex(ValueError, "unavailable"):
            parse_movie(html, EXAMPLE, Mock(side_effect=ValueError("unavailable")))

    def test_real_series_preserves_episode_order_and_language(self):
        movie = parse_movie((FIXTURES / "visionquest.html").read_text(), EXAMPLE)
        self.assertEqual(movie["title"], "ვიჟენქვესთი")
        self.assertEqual(len(movie["sources"]), 6)
        self.assertEqual([s["episode"] for s in movie["sources"]], [f"სერია {i}" for i in range(1, 7)])
        self.assertEqual({s["language"] for s in movie["sources"]}, {"ქართული"})
        self.assertEqual({s["season"] for s in movie["sources"]}, {"1"})

    def test_movie_quality_does_not_replace_language(self):
        html = '<h1>ფილმი</h1><script>let x={sources:[{"file":"https://cdn.mykadri.net/a.mp4","label":"1080p"}]};</script>'
        source = parse_movie(html, EXAMPLE)["sources"][0]
        self.assertEqual(source["language"], "ქართული")
        self.assertEqual(source["quality"], "1080p")

    def test_guardians_justfile_movie_has_watch_source(self):
        movie = parse_movie((FIXTURES / "guardians.html").read_text(), EXAMPLE)
        self.assertEqual(movie["title"], "გალაქტიკის მცველები")
        self.assertEqual(len(movie["sources"]), 1)
        source = movie["sources"][0]
        self.assertTrue(source["url"].startswith("https://cdn2.justfile.store/"))
        self.assertEqual(source["language"], "ქართული")
        self.assertEqual(source["quality"], "720p")
        self.assertEqual(source["contentType"], "application/x-mpegURL")
        self.assertEqual(movie["notice"], "")

    def test_guardians_sequel_keeps_signed_georgian_source_on_new_cdn(self):
        movie = parse_movie((FIXTURES / "guardians2.html").read_text(), EXAMPLE)
        self.assertEqual(movie["title"], "გალაქტიკის მცველები 2")
        self.assertEqual(len(movie["sources"]), 1)
        source = movie["sources"][0]
        self.assertEqual(source["url"], "https://storage.mykadricdn.store/storage/playlists/2025-04/40901/1/2n5d05U4Yp.m3u8?md5=fixture-signature&expires=1794675600&sid=fixture-session")
        self.assertEqual(source["language"], "ქართული")
        self.assertEqual(source["quality"], "720p")
        self.assertEqual(source["contentType"], "application/x-mpegURL")
        self.assertEqual(movie["notice"], "")

    def test_new_cdn_support_keeps_host_and_https_restrictions(self):
        valid = "https://storage.mykadricdn.store/a.m3u8?md5=test&expires=123&sid=test"
        self.assertEqual(media_url(valid), valid)
        for url in ("https://mykadricdn.store.evil.test/a.m3u8", "https://notmykadricdn.store/a.m3u8", "http://storage.mykadricdn.store/a.m3u8", "https://user@storage.mykadricdn.store/a.m3u8", "https://storage.mykadricdn.store:8000/a.m3u8", "https://storage.mykadricdn.store/player.html"):
            with self.subTest(url=url):
                self.assertIsNone(media_url(url))

    def test_movie_wrapper_keeps_language_and_quality(self):
        html = '<h1>ფილმი</h1><script>let x={movie:[{"label":"ინგლისური","sources":[{"file":"https://cdn2.justfile.store/a.m3u8","label":"1080p"}]}]};</script>'
        sources = parse_movie(html, EXAMPLE)["sources"]
        self.assertEqual(len(sources), 1)
        self.assertEqual(sources[0]["language"], "ინგლისური")
        self.assertEqual(sources[0]["quality"], "1080p")

    def test_justfile_support_does_not_accept_lookalike_hosts(self):
        self.assertEqual(media_url("https://cdn2.justfile.store/a.m3u8?token=test"), "https://cdn2.justfile.store/a.m3u8?token=test")
        for url in ("https://justfile.store.evil.test/a.m3u8", "https://notjustfile.store/a.m3u8", "http://cdn2.justfile.store/a.m3u8", "https://user@cdn2.justfile.store/a.m3u8", "https://cdn2.justfile.store:8000/a.m3u8"):
            with self.subTest(url=url):
                self.assertIsNone(media_url(url))

    def test_embed_only_is_reported_without_fake_media(self):
        movie = parse_movie('<h1>ფილმი</h1><iframe src="https://external.test/embed"></iframe>', EXAMPLE)
        self.assertEqual(movie["sources"], [])
        self.assertTrue(movie["notice"])

    def test_home_alone_returns_both_named_recordings_in_site_order(self):
        html = (FIXTURES / "home-alone.html").read_text()
        responses = json.loads((FIXTURES / "home-alone-languages.json").read_text())
        load = Mock(side_effect=lambda token: responses[token]["languages"])
        movie = parse_movie(html, EXAMPLE, load)
        self.assertEqual([c.args[0] for c in load.call_args_list], ["fixture-original", "fixture-voiceover"])
        self.assertEqual(movie["title"], "მარტო სახლში")
        self.assertEqual(movie["notice"], "")
        self.assertEqual([s["audioVersion"] for s in movie["sources"]], ["ორიგინალი", "ჩახმოვანებული"])
        for index, token in enumerate(("fixture-original", "fixture-voiceover")):
            source = movie["sources"][index]
            self.assertEqual((source["season"], source["episode"], source["language"], source["id"]), ("", "", "ქართული", str(index)))
            self.assertEqual(source["url"], responses[token]["languages"][0]["sources"][0]["file"])

    def test_inline_recording_survives_failed_lookup_for_other_version(self):
        html = (FIXTURES / "home-alone.html").read_text()
        original = json.loads((FIXTURES / "home-alone-languages.json").read_text())["fixture-original"]["languages"]
        html = html.replace('"languages":[]', '"languages":' + json.dumps(original), 1)
        load = Mock(side_effect=ValueError("temporary failure"))
        movie = parse_movie(html, EXAMPLE, load)
        load.assert_called_once_with("fixture-voiceover")
        self.assertEqual([s["audioVersion"] for s in movie["sources"]], ["ორიგინალი"])

    def test_all_failed_audio_lookups_allow_retry(self):
        html = (FIXTURES / "home-alone.html").read_text()
        with self.assertRaisesRegex(ValueError, "temporary failure"):
            parse_movie(html, EXAMPLE, Mock(side_effect=ValueError("temporary failure")))

    def test_untrusted_urls_rejected(self):
        for url in ["http://mykadri.tv/a", "https://mykadri.tv.evil.test/", "https://127.0.0.1/", "https://user@mykadri.tv/", "https://mykadri.tv:8000/",
                    "https://mykadri.ai.evil.test/", "http://mykadri.ai/", "https://user@mykadri.ai/", "https://mykadri.ai:8000/"]:
            with self.subTest(url=url), self.assertRaises(ValueError):
                page_url(url)
        self.assertIsNone(media_url("https://evil.test/a.m3u8"))

    def test_redirects_are_validated(self):
        response = Mock(is_redirect=True, headers={"Location": "http://127.0.0.1/private"})
        with patch("mykadri.requests.get", return_value=response), self.assertRaises(ValueError):
            fetch_page(EXAMPLE)

    def test_old_bookmark_fetches_current_site_directly_and_preserves_encoding(self):
        path = "/123-%E1%83%90.html?q=a%26b#player"
        current = "https://mykadri.ai" + path
        redirected = "https://www.mykadri.ai" + path
        redirect = Mock(is_redirect=True, headers={"Location": redirected})
        result = Mock(is_redirect=False, url=redirected, content=b"movie", text="movie")
        with patch("mykadri.requests.get", side_effect=[redirect, result]) as get:
            self.assertEqual(fetch_page("https://www.mykadri.com:443" + path), ("movie", current))
        self.assertEqual([call.args[0] for call in get.call_args_list], [current, redirected])

    def test_catalog_deduplicates(self):
        html = (FIXTURES / "home.html").read_text()
        items = parse_catalog(html.replace("https://mykadri.tv/", "https://mykadri.ai/") + html)
        self.assertEqual(len(items), 6)
        self.assertTrue(all(x["url"].startswith("https://mykadri.ai/") for x in items))
        self.assertTrue(all("w342" in x["image"] for x in items))

    def test_relative_hero_link_uses_the_current_page(self):
        html = "<article class='hero-slide' data-href='123-film.html'><img alt='ფილმი'></article>"
        cards = parse_catalog(html, "https://mykadri.ai/list/")
        self.assertEqual(cards[0]["url"], "https://mykadri.ai/list/123-film.html")

    def test_blank_poster_sources_fall_back_without_dropping_cards(self):
        cards = parse_catalog((FIXTURES / "catalog-poster-fallback.html").read_text())
        self.assertEqual([card["image"] for card in cards], [
            "https://img.mykadri.click/first.jpg", "https://image.tmdb.org/t/p/w342/second.jpg"
        ])


class ApiTest(unittest.TestCase):
    def setUp(self):
        self.client = server.app.test_client()
        self.base = f"http://localhost:{server.PORT}"
        self.headers = {"Origin": self.base, "X-Kadri-Token": server.token}

    def test_cross_origin_control_is_blocked(self):
        r = self.client.post("/api/control", base_url=self.base, headers={"Origin": "https://evil.test"}, json={"action": "stop"})
        self.assertEqual(r.status_code, 403)

    def test_token_is_required(self):
        r = self.client.post("/api/control", base_url=self.base, headers={"Origin": self.base}, json={"action": "stop"})
        self.assertEqual(r.status_code, 403)

    def test_resolve_and_cast_uses_server_source(self):
        html = (FIXTURES / "visionquest.html").read_text()
        with patch("mykadri._page_response", return_value=Mock(text=html, url=EXAMPLE)):
            r = self.client.post("/api/resolve", base_url=self.base, headers=self.headers, json={"url": EXAMPLE})
        self.assertEqual(r.status_code, 200)
        with patch.object(server.manager, "play", return_value={"connected": True}) as play:
            r = self.client.post("/api/cast", base_url=self.base, headers=self.headers, json={"url": EXAMPLE, "sourceId": "0", "mediaUrl": "http://evil.test"})
            self.assertEqual(r.status_code, 200)
            self.assertTrue(play.call_args.args[1]["url"].startswith("https://cdn2.mykadri.net/"))

    def test_village_resolves_with_the_page_session_and_returns_a_native_source(self):
        url = "https://mykadri.ai/3062-saidumlo-tye-the-village.html"
        html = (FIXTURES / "village.html").read_text()
        payload = (FIXTURES / "village-languages.json").read_bytes()
        with patch("mykadri.requests.Session") as session:
            client = session.return_value.__enter__.return_value
            client.get.return_value = Mock(is_redirect=False, content=html.encode(), text=html, url=url)
            client.post.return_value = Mock(status_code=200, content=payload)
            client.post.return_value.json.return_value = json.loads(payload)
            result = self.client.post("/api/resolve", base_url=self.base, headers=self.headers, json={"url": url})
        self.assertEqual(result.status_code, 200)
        movie = result.get_json()
        self.assertEqual(movie["title"], "საიდუმლო ტყე")
        self.assertEqual(len(movie["sources"]), 1)
        source = movie["sources"][0]
        self.assertEqual((source["language"], source["quality"], source["contentType"]), ("ქართული", "720p", "application/x-mpegURL"))
        self.assertEqual(source["url"], json.loads(payload)["languages"][0]["sources"][0]["file"])
        client.post.assert_called_once()
        lookup = client.post.call_args
        self.assertEqual(lookup.args[0], "https://mykadri.ai/engine/plugins/jwp-fields/api/episode.php")
        self.assertEqual(lookup.kwargs["data"], {"token": "v3_fixture_village"})
        self.assertEqual(lookup.kwargs["headers"]["Referer"], url)
        self.assertEqual(lookup.kwargs["headers"]["X-JWP-Episode"], "1")
        self.assertFalse(lookup.kwargs["allow_redirects"])


class CastTest(unittest.TestCase):
    def test_private_ipv4_required(self):
        manager = CastManager()
        for host in ["127.0.0.1", "8.8.8.8", "169.254.169.254", "::1"]:
            with self.subTest(host=host), self.assertRaises(ValueError):
                manager.connect(host=host)

    def test_load_failure_is_not_reported_as_success(self):
        manager = CastManager()
        manager.cast = Mock()
        manager.cast.media_controller.quick_play.side_effect = RuntimeError("LOAD_FAILED")
        movie = parse_movie((FIXTURES / "visionquest.html").read_text(), EXAMPLE)
        with self.assertRaises(RuntimeError):
            manager.play(movie, movie["sources"][0])
        self.assertIsNone(manager.active)


if __name__ == "__main__":
    unittest.main()
