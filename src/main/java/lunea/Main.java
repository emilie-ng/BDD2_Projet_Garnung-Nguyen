package lunea;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.regex.*;
import lunea.Db.Role;

/** API REST LUNÉA. Rôle via en-tête X-Role (client|gestionnaire|admin) ; le client est identifié par son compte MySQL. */
public class Main {
    static final Gson G = new Gson();
    static final Pattern STOCK = Pattern.compile("^/api/produits/(\\d+)/stock$");
    static final Pattern PROD = Pattern.compile("^/api/produits/(\\d+)$");
    static final Pattern ANNUL = Pattern.compile("^/api/commandes/(\\d+)/annuler$");

    static class HttpErr extends RuntimeException {
        final int code;
        HttpErr(int code, String msg) { super(msg); this.code = code; }
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(Db.env("PORT", "8080"));
        HttpServer s = HttpServer.create(new InetSocketAddress(port), 0);
        s.createContext("/api", Main::handle);
        s.createContext("/", Web::handle);
        s.start();
        System.out.println("LUNÉA : http://localhost:" + port + "  (API : /api)");
    }

    static void handle(HttpExchange ex) throws IOException {
        Headers h = ex.getResponseHeaders();
        h.add("Access-Control-Allow-Origin", "*");
        h.add("Access-Control-Allow-Headers", "Content-Type,X-Role");
        h.add("Access-Control-Allow-Methods", "GET,POST,DELETE,OPTIONS");
        try {
            if (ex.getRequestMethod().equals("OPTIONS")) { send(ex, 204, null); return; }
            Role role = Role.parse(ex.getRequestHeaders().getFirst("X-Role"));
            if (role == null) throw new HttpErr(401, "En-tête X-Role requis (client | gestionnaire | admin).");
            try (Connection c = Db.open(role)) {
                Object res = route(ex, role, c);
                send(ex, 200, res);
            }
        } catch (HttpErr e) {
            send(ex, e.code, Map.of("erreur", e.getMessage()));
        } catch (SQLException e) {
            // 45000 = erreur métier levée par un trigger / une procédure (stock insuffisant, ...)
            if ("45000".equals(e.getSQLState())) send(ex, 409, Map.of("erreur", e.getMessage()));
            else if (e.getErrorCode() == 1451) send(ex, 409, Map.of("erreur", "Suppression impossible : produit utilisé dans des commandes ou mouvements."));
            else if ("42000".equals(e.getSQLState()) || e.getErrorCode() == 1142 || e.getErrorCode() == 1370)
                send(ex, 403, Map.of("erreur", "Droit refusé pour ce rôle."));
            else { e.printStackTrace(); send(ex, 500, Map.of("erreur", "Erreur base de données.")); }
        } catch (IllegalArgumentException | NullPointerException | JsonParseException | IllegalStateException e) {
            send(ex, 400, Map.of("erreur", "Requête invalide."));
        } catch (Exception e) {
            e.printStackTrace(); send(ex, 500, Map.of("erreur", "Erreur serveur."));
        }
    }

    static Object route(HttpExchange ex, Role role, Connection c) throws Exception {
        String m = ex.getRequestMethod(), p = ex.getRequestURI().getPath();
        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
        ProduitDao produits = ProduitDao.of(c);
        CommandeDao cmds = CommandeDao.of(c);
        StatsDao stats = StatsDao.of(c);
        Matcher mt;

        if (m.equals("GET") && p.equals("/api/categories")) return produits.categories();
        if (m.equals("GET") && p.equals("/api/produits"))
            return produits.findAll(q.get("cat") == null ? null : Integer.valueOf(q.get("cat")), q.get("q"));
        if (m.equals("DELETE") && (mt = PROD.matcher(p)).matches()) {   // le droit DELETE est vérifié par MySQL (admin seulement)
            produits.supprimer(Integer.parseInt(mt.group(1)));
            return Map.of("ok", true);
        }
        if (m.equals("GET") && p.equals("/api/remise"))
            return Map.of("remise", cmds.remise(Double.parseDouble(q.get("montant"))));

        if (m.equals("POST") && p.equals("/api/commandes")) {
            allow(role, Role.client);
            List<CommandeDao.Item> items = new ArrayList<>();
            for (JsonElement e : body(ex).getAsJsonArray("items")) {
                JsonObject o = e.getAsJsonObject();
                items.add(new CommandeDao.Item(o.get("id").getAsInt(), o.get("q").getAsInt()));
            }
            return Map.of("id_commande", cmds.valider(items));
        }
        if (m.equals("GET") && p.equals("/api/commandes"))
            return role == Role.client ? cmds.mesCommandes() : cmds.toutes();

        if (m.equals("POST") && (mt = ANNUL.matcher(p)).matches()) {
            allow(role, Role.admin);
            cmds.annuler(Integer.parseInt(mt.group(1)));
            return Map.of("ok", true);
        }
        if (m.equals("POST") && (mt = STOCK.matcher(p)).matches()) {
            allow(role, Role.gestionnaire, Role.admin);
            produits.entreeStock(Integer.parseInt(mt.group(1)), body(ex).get("quantite").getAsInt());
            return Map.of("ok", true);
        }
        if (m.equals("GET") && p.equals("/api/mouvements")) {
            allow(role, Role.gestionnaire, Role.admin);
            return cmds.mouvements();
        }
        if (m.equals("GET") && p.equals("/api/dashboard")) {
            allow(role, Role.gestionnaire, Role.admin);
            stats.refreshVentes();
            return Map.of("kpis", stats.kpis(), "ventes_par_categorie", stats.ventesParCategorie(),
                          "stats_clients", stats.statsClients());
        }
        throw new HttpErr(404, "Route inconnue.");
    }

    static void allow(Role r, Role... ok) {
        for (Role x : ok) if (x == r) return;
        throw new HttpErr(403, "Action non autorisée pour le rôle " + r + ".");
    }
    static JsonObject body(HttpExchange ex) throws IOException {
        try (Reader r = new InputStreamReader(ex.getRequestBody(), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        }
    }
    static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            String[] a = kv.split("=", 2);
            m.put(URLDecoder.decode(a[0], StandardCharsets.UTF_8),
                  a.length > 1 ? URLDecoder.decode(a[1], StandardCharsets.UTF_8) : "");
        }
        return m;
    }
    static void send(HttpExchange ex, int code, Object o) throws IOException {
        if (o == null) { ex.sendResponseHeaders(code, -1); ex.close(); return; }
        byte[] b = G.toJson(o).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
