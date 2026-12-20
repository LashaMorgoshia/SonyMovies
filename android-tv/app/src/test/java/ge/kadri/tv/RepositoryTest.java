package ge.kadri.tv;

import org.junit.Test;
import static org.junit.Assert.*;
import org.json.*;
import org.jsoup.Jsoup;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RepositoryTest {
    private String fixture(String name) throws Exception { return new String(Files.readAllBytes(Paths.get(System.getProperty("fixtureDir"),name)),java.nio.charset.StandardCharsets.UTF_8); }
    @Test public void seriesKeepsAllSixGeorgianEpisodes() throws Exception {
        JSONObject movie=Repository.parseMovie(Jsoup.parse(fixture("visionquest.html")),Repository.EXAMPLE);
        assertEquals("ვიჟენქვესთი",movie.getString("title"));JSONArray sources=movie.getJSONArray("sources");assertEquals(6,sources.length());
        for(int i=0;i<6;i++){JSONObject s=sources.getJSONObject(i);assertEquals("სერია "+(i+1),s.getString("episode"));assertEquals("ქართული",s.getString("language"));assertEquals("1",s.getString("season"));}
    }
    private static JSONArray episodeLanguages(String token) throws org.json.JSONException {
        JSONObject file = new JSONObject().put("type", "hls")
            .put("file", "https://storage.mykadricdn.store/fixture/" + token + ".m3u8?sid=fixture");
        return new JSONArray().put(new JSONObject().put("label", "ქართული").put("sources", new JSONArray().put(file)));
    }
    @Test public void abcMurdersResolvesAllThreeEpisodesInOrder() throws Exception {
        List<String> calls = new ArrayList<>();
        List<JSONArray> responses = Arrays.asList(episodeLanguages("abc-one"), episodeLanguages("abc-two"), episodeLanguages("abc-three"));
        JSONObject movie = Repository.parseMovie(Jsoup.parse(fixture("abc-murders.html")), Repository.HOME, token -> {
            calls.add(token);
            return responses.get(calls.size() - 1);
        });
        assertFalse(movie.getBoolean("externalOnly"));
        assertEquals(Arrays.asList("abc-one", "abc-two", "abc-three"), calls);
        JSONArray sources = movie.getJSONArray("sources");
        assertEquals(3, sources.length());
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.getJSONObject(i);
            assertEquals(String.valueOf(i), source.getString("id"));
            assertEquals("1", source.getString("season"));
            assertEquals("სერია " + (i + 1), source.getString("episode"));
            assertEquals("ქართული", source.getString("language"));
            assertFalse(source.has("audioVersion"));
            assertTrue(source.getString("url").endsWith("/" + calls.get(i) + ".m3u8?sid=fixture"));
        }
    }
    @Test public void unavailableEpisodesDoNotRenumberOthersOrHideInlineSources() throws Exception {
        String html = fixture("abc-murders.html").replace("\"languages\":[],\"_lazyEpisode\":\"abc-two\"",
            "\"languages\":" + episodeLanguages("inline"));
        JSONArray last = episodeLanguages("abc-three");
        JSONArray sources = Repository.parseMovie(Jsoup.parse(html), Repository.HOME, token -> {
            if ("abc-one".equals(token)) throw new java.io.IOException("offline");
            assertEquals("abc-three", token);
            return last;
        }).getJSONArray("sources");
        assertEquals(2, sources.length());
        assertEquals("სერია 2", sources.getJSONObject(0).getString("episode"));
        assertEquals("სერია 3", sources.getJSONObject(1).getString("episode"));
    }
    @Test public void untrustedEpisodeSourcesNeverFallBackToTrailers() throws Exception {
        String html = fixture("abc-murders.html") + "<video src='https://cdn.mykadri.net/trailer.mp4'></video>";
        JSONArray invalid = new JSONArray("[{\"sources\":[{\"file\":\"https://example.test/playlist.m3u8\"}]}]");
        JSONObject movie = Repository.parseMovie(Jsoup.parse(html), Repository.HOME, token -> invalid);
        assertEquals(0, movie.getJSONArray("sources").length());
        assertFalse(movie.getBoolean("externalOnly"));
    }
    @Test public void sharedEpisodeLookupKeepsSeparateSeasons() throws Exception {
        String html = "<h1>სერიალი</h1><script>playlist: {"
            + "\"1\":[{\"title\":\"სერია 3\",\"sources\":[],\"_lazyEpisode\":\"shared\"}],"
            + "\"2\":[{\"_lazyEpisode\":\"shared\"}]}</script>";
        List<String> calls = new ArrayList<>();
        JSONArray languages = episodeLanguages("shared");
        JSONArray sources = Repository.parseMovie(Jsoup.parse(html), Repository.HOME, token -> {
            calls.add(token);
            return languages;
        }).getJSONArray("sources");
        assertEquals(Arrays.asList("shared"), calls);
        assertEquals(2, sources.length());
        assertEquals("1", sources.getJSONObject(0).getString("season"));
        assertEquals("სერია 3", sources.getJSONObject(0).getString("episode"));
        assertEquals("2", sources.getJSONObject(1).getString("season"));
        assertEquals("სერია 1", sources.getJSONObject(1).getString("episode"));
    }
    @Test(expected=java.io.IOException.class) public void allEpisodeLookupsFailingAllowsRetry() throws Exception {
        Repository.parseMovie(Jsoup.parse(fixture("abc-murders.html")), Repository.HOME, token -> {
            throw new java.io.IOException("unavailable");
        });
    }
    @Test public void qualityIsNotTreatedAsLanguage() throws Exception {
        String html="<h1>ფილმი</h1><script>let x={sources:[{\"file\":\"https://cdn.mykadri.net/a.mp4\",\"label\":\"1080p\"}]};</script>";
        JSONObject source=Repository.parseMovie(Jsoup.parse(html),Repository.EXAMPLE).getJSONArray("sources").getJSONObject(0);
        assertEquals("ქართული",source.getString("language"));assertEquals("1080p",source.getString("quality"));
    }
    @Test public void guardiansJustfileMovieHasWatchSource() throws Exception {
        JSONObject movie=Repository.parseMovie(Jsoup.parse(fixture("guardians.html")),Repository.EXAMPLE);
        assertEquals("გალაქტიკის მცველები",movie.getString("title"));
        JSONArray sources=movie.getJSONArray("sources");assertEquals(1,sources.length());
        JSONObject source=sources.getJSONObject(0);
        assertTrue(source.getString("url").startsWith("https://cdn2.justfile.store/"));
        assertEquals("ქართული",source.getString("language"));assertEquals("720p",source.getString("quality"));
    }
    @Test public void guardiansSequelKeepsTheSignedGeorgianSourceOnTheNewCdn() throws Exception {
        JSONObject movie=Repository.parseMovie(Jsoup.parse(fixture("guardians2.html")),Repository.HOME+"4438-guardians-vol-2.html");
        assertEquals("გალაქტიკის მცველები 2",movie.getString("title"));
        JSONArray sources=movie.getJSONArray("sources");assertEquals(1,sources.length());
        JSONObject source=sources.getJSONObject(0);
        assertEquals("https://storage.mykadricdn.store/storage/playlists/2025-04/40901/1/2n5d05U4Yp.m3u8?md5=fixture-signature&expires=1794675600&sid=fixture-session",source.getString("url"));
        assertEquals("ქართული",source.getString("language"));assertEquals("720p",source.getString("quality"));assertFalse(movie.getBoolean("externalOnly"));
    }
    @Test public void newCdnSupportKeepsHostAndHttpsRestrictions() {
        assertEquals("https://storage.mykadricdn.store/a.m3u8?md5=test&expires=123&sid=test",Repository.mediaUrl("https://storage.mykadricdn.store/a.m3u8?md5=test&expires=123&sid=test"));
        for(String url:new String[]{"https://mykadricdn.store.evil.test/a.m3u8","https://notmykadricdn.store/a.m3u8","http://storage.mykadricdn.store/a.m3u8","https://user@storage.mykadricdn.store/a.m3u8","https://storage.mykadricdn.store:8000/a.m3u8","https://storage.mykadricdn.store/player.html"})assertNull(Repository.mediaUrl(url));
    }
    @Test public void villageResolvesThePageTokenToANativeGeorgianSource() throws Exception {
        JSONArray languages = new JSONObject(fixture("village-languages.json")).getJSONArray("languages");
        JSONObject movie = Repository.parseMovie(Jsoup.parse(fixture("village.html")),
            Repository.HOME + "3062-saidumlo-tye-the-village.html", token -> {
                assertEquals("v3_fixture_village", token);
                return languages;
            });
        assertEquals("საიდუმლო ტყე", movie.getString("title"));
        assertFalse(movie.getBoolean("externalOnly"));
        JSONArray sources = movie.getJSONArray("sources");
        assertEquals(1, sources.length());
        JSONObject source = sources.getJSONObject(0);
        assertEquals("ქართული", source.getString("language"));
        assertEquals("720p", source.getString("quality"));
        assertEquals(languages.getJSONObject(0).getJSONArray("sources").getJSONObject(0).getString("file"), source.getString("url"));
    }
    @Test public void unsupportedLazyMediaCannotTurnAnEmbedOrTrailerIntoAWatchSource() throws Exception {
        String html = fixture("village.html") + "<video src='https://cdn.mykadri.net/trailer.mp4'></video>";
        JSONArray languages = new JSONObject(fixture("village-languages.json")).getJSONArray("languages");
        languages.getJSONObject(0).getJSONArray("sources").getJSONObject(0).put("file", "https://example.test/embed");
        JSONObject movie = Repository.parseMovie(Jsoup.parse(html), Repository.HOME, token -> languages);
        assertEquals(0, movie.getJSONArray("sources").length());
        assertFalse(movie.getBoolean("externalOnly"));
    }
    @Test(expected=java.io.IOException.class) public void failedLookupCanBeRetriedFromTheMoviePage() throws Exception {
        Repository.parseMovie(Jsoup.parse(fixture("village.html")), Repository.HOME, token -> {
            throw new java.io.IOException("temporary failure");
        });
    }
    @Test public void homeAloneHasTwoNamedMovieVersionsInSiteOrder() throws Exception {
        JSONObject responses = new JSONObject(fixture("home-alone-languages.json"));
        List<String> requested = new ArrayList<>();
        JSONObject movie = Repository.parseMovie(Jsoup.parse(fixture("home-alone.html")), Repository.HOME, token -> {
            requested.add(token);
            return responses.optJSONObject(token).optJSONArray("languages");
        });
        assertEquals(Arrays.asList("fixture-original", "fixture-voiceover"), requested);
        assertEquals("მარტო სახლში", movie.getString("title"));
        assertFalse(movie.getBoolean("externalOnly"));
        JSONArray sources = movie.getJSONArray("sources");
        assertEquals(2, sources.length());
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.getJSONObject(i);
            assertEquals(Arrays.asList("ორიგინალი", "ჩახმოვანებული").get(i), source.getString("audioVersion"));
            assertEquals("", source.getString("season"));
            assertEquals("", source.getString("episode"));
            assertEquals("ქართული", source.getString("language"));
            assertEquals(String.valueOf(i), source.getString("id"));
            assertEquals(responses.getJSONObject(requested.get(i)).getJSONArray("languages").getJSONObject(0)
                .getJSONArray("sources").getJSONObject(0).getString("file"), source.getString("url"));
        }
    }
    @Test public void oneUnavailableRecordingDoesNotHideTheOther() throws Exception {
        JSONArray good = new JSONObject(fixture("home-alone-languages.json")).getJSONObject("fixture-voiceover").getJSONArray("languages");
        JSONObject movie = Repository.parseMovie(Jsoup.parse(fixture("home-alone.html")), Repository.HOME, token -> {
            if ("fixture-original".equals(token)) throw new java.io.IOException("temporary failure");
            return good;
        });
        JSONArray sources = movie.getJSONArray("sources");
        assertEquals(1, sources.length());
        assertEquals("ჩახმოვანებული", sources.getJSONObject(0).getString("audioVersion"));
    }
    @Test public void aMovieAudioPlaylistCannotFallBackToATrailerOrIframe() throws Exception {
        String html = fixture("home-alone.html") + "<video src='https://cdn.mykadri.net/trailer.mp4'></video>";
        JSONArray invalid = new JSONArray("[{\"label\":\"ქართული\",\"sources\":[{\"file\":\"https://example.test/embed.mp4\"}]}]");
        JSONObject movie = Repository.parseMovie(Jsoup.parse(html), Repository.HOME, token -> invalid);
        assertEquals(0, movie.getJSONArray("sources").length());
        assertFalse(movie.getBoolean("externalOnly"));
    }
    @Test public void movieWrapperKeepsLanguageAndQuality() throws Exception {
        String html="<h1>ფილმი</h1><script>let x={movie:[{\"label\":\"ინგლისური\",\"sources\":[{\"file\":\"https://cdn2.justfile.store/a.m3u8\",\"label\":\"1080p\"}]}]};</script>";
        JSONArray sources=Repository.parseMovie(Jsoup.parse(html),Repository.EXAMPLE).getJSONArray("sources");assertEquals(1,sources.length());
        assertEquals("ინგლისური",sources.getJSONObject(0).getString("language"));assertEquals("1080p",sources.getJSONObject(0).getString("quality"));
    }
    @Test public void justfileLookalikeHostsAreRejected() {
        assertEquals("https://cdn2.justfile.store/a.m3u8?token=test",Repository.mediaUrl("https://cdn2.justfile.store/a.m3u8?token=test"));
        for(String url:new String[]{"https://justfile.store.evil.test/a.m3u8","https://notjustfile.store/a.m3u8","http://cdn2.justfile.store/a.m3u8","https://user@cdn2.justfile.store/a.m3u8","https://cdn2.justfile.store:8000/a.m3u8"})assertNull(Repository.mediaUrl(url));
    }
    @Test public void catalogDoesNotDuplicateMovies() throws Exception {
        String oldCatalog = fixture("home.html");
        String newCatalog = oldCatalog.replace("https://mykadri.tv/", "https://mykadri.ai/");
        JSONArray items = Repository.parseCatalog(Jsoup.parse(newCatalog + oldCatalog, Repository.HOME));
        assertEquals(6, items.length());
        for (int i = 0; i < items.length(); i++) assertTrue(items.getJSONObject(i).getString("url").startsWith("https://mykadri.ai/"));
    }
    @Test public void relativeHeroMovieLinksUseThePageAddress() throws Exception {
        String html = "<article class='hero-slide' data-href='123-film.html'><img alt='ფილმი'></article>";
        JSONArray items = Repository.parseCatalog(Jsoup.parse(html, "https://mykadri.ai/list/"));
        assertEquals("https://mykadri.ai/list/123-film.html", items.getJSONObject(0).getString("url"));
    }
    @Test public void blankPosterSourcesFallBackWithoutDroppingCards() throws Exception {
        JSONArray items = Repository.parseCatalog(Jsoup.parse(fixture("catalog-poster-fallback.html"), Repository.HOME));
        assertEquals(2, items.length());
        assertEquals("https://img.mykadri.click/first.jpg", items.getJSONObject(0).getString("image"));
        assertEquals("https://image.tmdb.org/t/p/w342/second.jpg", items.getJSONObject(1).getString("image"));
    }
    @Test public void categorySelectionLoadsItsOwnCatalogueInsteadOfTheHomePage() throws Exception {
        CatalogCategory series=CatalogCategory.ITEMS.stream().filter(c->c.title.equals("სერიალები")).findFirst().get();
        CatalogCategory comedy=CatalogCategory.ITEMS.stream().filter(c->c.title.equals("კომედია")).findFirst().get();
        assertEquals("https://mykadri.ai/serialebi_qartulad/",Repository.catalogUrl("",series));
        assertEquals("https://mykadri.ai/filmebiqartulad/komedia/",Repository.catalogUrl("  ",comedy));
        assertEquals(Repository.HOME,Repository.catalogUrl("",CatalogCategory.ALL));
    }
    @Test public void searchRemainsGlobalAfterSelectingACategoryAndEncodesTheQuery() throws Exception {
        String query="გრუტი & Groot?";
        String url=Repository.catalogUrl("  "+query+"  ",CatalogCategory.ITEMS.get(2));
        assertTrue(url.startsWith(Repository.HOME+"?do=search&subaction=search&story="));
        assertEquals(query,java.net.URLDecoder.decode(url.split("story=",2)[1],"UTF-8"));
    }
    @Test public void externalAndLocalUrlsAreRejected() {
        for(String url:new String[]{"http://mykadri.tv/", "https://mykadri.tv.evil.test/", "https://127.0.0.1/", "https://user@mykadri.tv/", "https://mykadri.ai.evil.test/", "http://mykadri.ai/", "https://user@mykadri.ai/", "https://mykadri.ai:8000/"}) {try{Repository.pageUrl(url);fail(url);}catch(IllegalArgumentException expected){}}
        assertNull(Repository.mediaUrl("https://evil.test/a.m3u8"));
    }
    @Test public void embedOnlyHasNoInventedSource() throws Exception {assertEquals(0,Repository.parseMovie(Jsoup.parse("<h1>ფილმი</h1><iframe src='https://example.test/embed'></iframe>"),Repository.EXAMPLE).getJSONArray("sources").length());}
    @Test public void grootIsReportedAsExternalOnlyWithoutInventingANativeWatchSource() throws Exception {
        JSONObject movie=Repository.parseMovie(Jsoup.parse(fixture("groot.html")),"https://mykadri.tv/7697-me-var-gruti-i-am-groot.html");
        assertEquals("მე ვარ გრუტი",movie.getString("title"));assertEquals(0,movie.getJSONArray("sources").length());
        assertTrue(movie.getBoolean("externalOnly"));assertFalse(movie.has("embeds"));
    }
    @Test public void nativeMovieKeepsItsSourceWhenAnExternalAlternativeExists() throws Exception {
        String html="<h1>ფილმი</h1><script>let x={sources:[{\"file\":\"https://cdn.mykadri.net/a.mp4\",\"label\":\"1080p\"}]};</script><div class='language-player-panel'><iframe data-src='https://vidsrc.sh/embed/movie/tt123' src='about:blank'></iframe></div>";
        JSONObject movie=Repository.parseMovie(Jsoup.parse(html),Repository.EXAMPLE);
        assertEquals(1,movie.getJSONArray("sources").length());assertFalse(movie.getBoolean("externalOnly"));assertFalse(movie.has("embeds"));
    }
}
