package ge.kadri.tv;

import org.json.*;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.regex.*;

/** Read public metadata and direct video sources without running embedded players. */
public final class Repository {
    private static final String DOMAIN = "mykadri.ai";
    public static final String HOME = "https://" + DOMAIN + "/";
    public static final String EXAMPLE = HOME + "11881-vijenqvesti-visionquest-2.html";
    private static final Pattern CONFIG = Pattern.compile("\\b(movie|playlist|sources)\\s*:\\s*");
    private static final String PLAYER_API = "/engine/plugins/jwp-fields/api/episode.php";
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList(DOMAIN, "www." + DOMAIN, "mykadri.tv", "www.mykadri.tv", "mykadri.com", "www.mykadri.com"));
    private static final List<String> MEDIA_DOMAINS = Arrays.asList(DOMAIN, "mykadri.net", "mykadri.tv", "mykadri.com", "mykadricdn.store", "justfile.store");

    private static URI checkedPageUri(String raw) {
        URI uri = URI.create(raw.trim());
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !HOSTS.contains(host.toLowerCase(Locale.ROOT)) || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) throw new IllegalArgumentException("ჩაწერე MyKadri-ის HTTPS ბმული.");
        return uri;
    }

    public static String pageUrl(String raw) {
        URI uri = checkedPageUri(raw);
        StringBuilder url = new StringBuilder(HOME);
        if (!uri.getRawPath().isEmpty()) url.append(uri.getRawPath().substring(1));
        if (uri.getRawQuery() != null) url.append('?').append(uri.getRawQuery());
        if (uri.getRawFragment() != null) url.append('#').append(uri.getRawFragment());
        return url.toString();
    }

    /** Read history and cached TV cards written with any previous site address. */
    static JSONArray savedCards(String json) {
        JSONArray result = new JSONArray();
        Set<String> seen = new HashSet<>();
        try {
            JSONArray saved = new JSONArray(json);
            for (int i = 0; i < saved.length(); i++) {
                JSONObject card = saved.optJSONObject(i);
                if (card == null) continue;
                try {
                    String url = pageUrl(card.optString("url"));
                    if (seen.add(url)) result.put(card.put("url", url));
                } catch (IllegalArgumentException ignored) { }
            }
        } catch (JSONException ignored) { }
        return result;
    }
    static String mediaUrl(String raw) {
        try {
            URI u = URI.create(raw.trim()); String h = u.getHost();
            if (!"https".equals(u.getScheme()) || h == null || u.getUserInfo() != null || (u.getPort() != -1 && u.getPort() != 443)) return null;
            boolean allowed = false;
            for (String d : MEDIA_DOMAINS) if (h.equals(d) || h.endsWith("." + d)) allowed = true;
            if (!allowed || !u.getPath().toLowerCase(Locale.ROOT).matches(".*\\.(m3u8|mp4)$")) return null;
            return u.toString();
        } catch (Exception e) { return null; }
    }
    static Document fetch(String raw) throws Exception {
        String url = pageUrl(raw);
        Connection session = Jsoup.newSession().userAgent("Mozilla/5.0 KadriTV/1.0").timeout(25000)
            .maxBodySize(4000000).followRedirects(false).ignoreHttpErrors(true);
        for (int n=0; n<5; n++) {
            Connection.Response r = session.newRequest(url).execute();
            if (r.statusCode() >= 300 && r.statusCode() < 400 && r.hasHeader("Location")) { url = checkedPageUri(URI.create(url).resolve(r.header("Location")).toString()).toString(); continue; }
            if (r.statusCode() != 200) throw new IllegalStateException("MyKadri მიუწვდომელია (" + r.statusCode() + "). სცადე ხელახლა.");
            return r.parse();
        }
        throw new IllegalStateException("გვერდის გადამისამართება ვერ დასრულდა.");
    }
    public static JSONObject movie(String url) throws Exception {
        Document doc = fetch(url);
        return parseMovie(doc, pageUrl(doc.location()), token -> loadMovieLanguages(doc, token));
    }

    interface MovieLanguages {
        JSONArray load(String token) throws IOException;
    }

    private static JSONArray loadMovieLanguages(Document doc, String token) throws IOException {
        URI page = checkedPageUri(doc.location());
        Connection.Response response = doc.connection().newRequest(page.resolve(PLAYER_API).toString())
            .method(Connection.Method.POST).data("token", token)
            .header("X-JWP-Episode", "1").header("Origin", "https://" + page.getRawAuthority())
            .referrer(page.toString()).followRedirects(false).ignoreContentType(true)
            .maxBodySize(256 * 1024).execute();
        if (response.statusCode() != 200) {
            throw new IOException("ვიდეოს წყარო ვერ ჩაიტვირთა (" + response.statusCode() + "). სცადე ხელახლა.");
        }
        try {
            JSONArray languages = new JSONObject(response.body()).optJSONArray("languages");
            if (languages != null && languages.length() > 0) return languages;
        } catch (JSONException ignored) { }
        throw new IOException("საიტმა ვიდეოს წყარო ვერ მოგვაწოდა. სცადე ხელახლა.");
    }
    static String text(Document d, String selector) { Element e = d.selectFirst(selector); return e == null ? "" : e.text(); }
    static String meta(Document d, String property) { Element e=d.selectFirst("meta[property=" + property + "]"); return e==null ? "" : e.attr("content"); }
    public static JSONObject parseMovie(Document doc, String url) throws Exception {
        return parseMovie(doc, url, null);
    }

    static JSONObject parseMovie(Document doc, String url, MovieLanguages loader) throws Exception {
        JSONArray sources = new JSONArray(); Set<String> seen = new HashSet<>();
        String movieToken = "";
        for (Element script: doc.select("script")) {
            String raw=script.data(); Matcher m=CONFIG.matcher(raw);
            while(m.find()) {
                try {
                    Object config = new JSONTokener(raw.substring(m.end())).nextValue();
                    if (movieToken.isEmpty() && "movie".equals(m.group(1)) && config instanceof JSONArray) {
                        JSONObject movie = ((JSONArray) config).optJSONObject(0);
                        if (movie != null && movie.opt("_lazyMovie") instanceof String) movieToken = movie.getString("_lazyMovie");
                    }
                    walk(config, "", "", "ქართული", sources, seen);
                } catch (JSONException ignored) { }
            }
        }
        if (sources.length() == 0 && !movieToken.isEmpty() && loader != null) {
            walk(loader.load(movieToken), "", "", "ქართული", sources, seen);
        }
        if (sources.length()==0 && movieToken.isEmpty()) {
            Matcher links=Pattern.compile("https?[^\\s<>\"']+\\.(?:m3u8|mp4)(?:\\?[^\\s<>\"']*)?").matcher(doc.html().replace("\\/", "/"));
            while(links.find()) { String source=mediaUrl(links.group()); if(source!=null && seen.add(source)) sources.put(new JSONObject().put("id",String.valueOf(sources.length())).put("url",source).put("season", "").put("episode", "").put("language", "ქართული").put("quality", "ავტომატური")); }
        }
        String title=text(doc,"h1"); if(title.isEmpty()) title=meta(doc,"og:title").split("\\|")[0];
        title=title.replace(" - ქართულად", "").trim();
        if(title.isEmpty()) throw new IllegalStateException("ფილმის გვერდი ვერ ამოვიცანი.");
        boolean hasEmbeddedPlayer=false;
        for(Element iframe:doc.select(".language-player-panel iframe")){
            String link=iframe.attr("data-src");if(link.isEmpty()||link.equals("about:blank"))link=iframe.attr("src");
            try{URI frame=URI.create(link);if("https".equals(frame.getScheme())&&frame.getHost()!=null)hasEmbeddedPlayer=true;}catch(IllegalArgumentException ignored){}
        }
        return new JSONObject().put("title",title).put("englishTitle",text(doc,".fullstory-title-en")).put("description",meta(doc,"og:description")).put("image",meta(doc,"og:image")).put("url",url).put("sources",sources).put("externalOnly",sources.length()==0&&movieToken.isEmpty()&&hasEmbeddedPlayer);
    }
    static void walk(Object value, String season, String episode, String language, JSONArray out, Set<String> seen) throws JSONException {
        if(value instanceof JSONArray) { JSONArray arr=(JSONArray)value; for(int i=0;i<arr.length();i++) walk(arr.get(i),season,episode,language,out,seen); }
        else if(value instanceof JSONObject) {
            JSONObject obj=(JSONObject)value; String label=obj.has("file")?language:obj.optString("label",language), title=obj.optString("title",episode), file=mediaUrl(obj.optString("file"));
            if(file!=null && seen.add(file+"|"+season+"|"+title+"|"+label)) out.put(new JSONObject().put("id",String.valueOf(out.length())).put("url",file).put("season",season).put("episode",title).put("language",label).put("quality",obj.optString("label","ავტომატური")));
            Iterator<String> keys=obj.keys(); while(keys.hasNext()) { String key=keys.next(); Object child=obj.get(key); if(child instanceof JSONObject || child instanceof JSONArray) walk(child,key.matches("\\d+")?key:season,title,label,out,seen); }
        }
    }
    public static JSONArray catalog(String query) throws Exception {
        return catalog(query,CatalogCategory.ALL);
    }
    static String catalogUrl(String query,CatalogCategory category) throws Exception {
        if(!query.trim().isEmpty())return HOME+"?do=search&subaction=search&story="+java.net.URLEncoder.encode(query.trim(),"UTF-8");
        return pageUrl(HOME+category.path);
    }
    static JSONArray catalog(String query,CatalogCategory category) throws Exception {
        return parseCatalog(fetch(catalogUrl(query,category)));
    }
    public static JSONArray parseCatalog(Document doc) throws JSONException {
        JSONArray items=new JSONArray(); Set<String> seen=new HashSet<>();
        org.jsoup.select.Elements cards=doc.select("article.poster-card, article.landscape-card");
        if(cards.isEmpty())cards=doc.select("article.hero-slide");
        for(Element card:cards) {
            Element a=card.selectFirst("a.card-media-link, a.card-info, a[href]"), image=card.selectFirst("img");
            String url=card.hasAttr("data-href")?card.absUrl("data-href"):(a==null?"":a.absUrl("href"));
            try { url=pageUrl(url); } catch(Exception e) { continue; }
            if(!URI.create(url).getPath().endsWith(".html") || !seen.add(url)) continue;
            String title=image==null?"":image.attr("alt");
            if(title.isEmpty()) { Element heading=card.selectFirst(".card-primary-title, .hero-logo"); title=heading==null?"ფილმი":heading.text(); }
            String picture = "";
            for (Element source : card.select("source[srcset]")) {
                String srcset = source.attr("srcset").trim();
                if (!srcset.isEmpty()) {
                    picture = srcset.split("\\s+", 2)[0];
                    break;
                }
            }
            if (picture.isEmpty() && image != null) {
                picture = image.attr("data-src").trim();
                if (picture.isEmpty()) picture = image.attr("src");
            }
            picture=picture.replaceAll("(https://image\\.tmdb\\.org/t/p/)(?:w\\d+|original)/","$1w342/");
            items.put(new JSONObject().put("url",url).put("title",title).put("image",picture));
            if(items.length()>=60) break;
        }
        return items;
    }
}
