package lunea;

import com.sun.net.httpserver.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.text.NumberFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import lunea.Db.Role;
import lunea.Models.*;

/** Interface web LUNÉA rendue côté serveur en Java (remplace le JavaScript du frontend, même HTML/CSS). */
public class Web {
    static class Sess {
        Role role = Role.client; String tab = "shop";
        Map<Integer, Integer> cart = new LinkedHashMap<>();
        Deque<String> log = new ArrayDeque<>();
        String flash; boolean flashErr;
    }
    static final Map<String, Sess> SESS = new ConcurrentHashMap<>();
    static final NumberFormat FR = NumberFormat.getCurrencyInstance(Locale.FRANCE);
    static final String CSS = css();
    static final Map<Role, String[][]> TABS = Map.of(
        Role.client, new String[][]{{"shop","Boutique"},{"cart","Panier"},{"orders","Mes commandes"},{"db","Base de données"}},
        Role.gestionnaire, new String[][]{{"shop","Catalogue"},{"stock","Stocks"},{"orders","Commandes"},{"dash","Tableau de bord"},{"db","Base de données"}},
        Role.admin, new String[][]{{"shop","Catalogue"},{"stock","Stocks"},{"orders","Commandes"},{"dash","Tableau de bord"},{"db","Base de données"}});
    static final String[][] X = {{"categorie","S","S","CRUD"},{"produit","S","SIU (pas DELETE)","CRUD"},{"clients","—","S","CRUD"},
        {"commande","via procédure","S","CRUD"},{"ligne_commande","—","S","CRUD"},{"paiement","—","S","CRUD"},{"mouvement_stock","—","SI","CRUD"}};

    static String css() {
        try (InputStream in = Web.class.getResourceAsStream("/style.css")) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        catch (IOException e) { return ""; }
    }
    static String esc(String s) { return s == null ? "" : s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;"); }
    static void log(Sess s, String sql) { s.log.addFirst(sql); while (s.log.size() > 30) s.log.removeLast(); }
    static String err(SQLException e) {
        if ("45000".equals(e.getSQLState())) return e.getMessage();
        if (e.getErrorCode() == 1142 || e.getErrorCode() == 1370) return "Droit refusé : ce rôle n'a pas la permission pour cette action.";
        if (e.getErrorCode() == 1451) return "Suppression impossible : ce produit apparaît dans des commandes ou des mouvements de stock.";
        return "Erreur base de données.";
    }

    public static void handle(HttpExchange ex) throws IOException {
        Sess s = session(ex);
        String path = ex.getRequestURI().getPath();
        try {
            Map<String, String> q = Main.query(ex.getRequestURI().getRawQuery());
            if (ex.getRequestMethod().equals("POST")) {
                String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                act(path, Main.query(raw), s);
                redirect(ex, "/"); return;
            }
            if (path.equals("/role")) {
                Role r = Role.parse(q.get("r"));
                if (r != null) { s.role = r; s.tab = "shop"; s.cart.clear(); }
                redirect(ex, "/"); return;
            }
            if (!path.equals("/")) { ex.sendResponseHeaders(404, -1); ex.close(); return; }
            if (q.get("tab") != null) s.tab = q.get("tab");
            byte[] b = page(s, q).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        } catch (Exception e) {
            e.printStackTrace();
            byte[] b = ("Erreur serveur : " + esc(e.getMessage())).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(500, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        }
    }

    static Sess session(HttpExchange ex) {
        String ck = ex.getRequestHeaders().getFirst("Cookie"), sid = null;
        if (ck != null) for (String p : ck.split(";\\s*")) if (p.startsWith("sid=")) sid = p.substring(4);
        if (sid == null || !SESS.containsKey(sid)) {
            sid = UUID.randomUUID().toString(); SESS.put(sid, new Sess());
            ex.getResponseHeaders().add("Set-Cookie", "sid=" + sid + "; Path=/; HttpOnly; SameSite=Lax");
        }
        return SESS.get(sid);
    }
    static void redirect(HttpExchange ex, String to) throws IOException {
        ex.getResponseHeaders().add("Location", to); ex.sendResponseHeaders(303, -1); ex.close();
    }

    // ---------- actions (équivalents de add / valider / annul / entree) ----------
    static void act(String path, Map<String, String> p, Sess s) {
        s.flash = null;
        try (Connection c = Db.open(s.role)) {
            ProduitDao produits = ProduitDao.of(c); CommandeDao cmds = CommandeDao.of(c);
            switch (path) {
                case "/add" -> {
                    int id = Integer.parseInt(p.get("id"));
                    Produit pr = produits.findAll(null, null).stream().filter(x -> x.id() == id).findFirst().orElseThrow();
                    int q = s.cart.getOrDefault(id, 0) + 1;
                    log(s, "INSERT INTO ligne_commande … -- trigger verifier_stock (BEFORE INSERT)");
                    if (q > pr.stock()) { s.flash = "Stock insuffisant pour ce produit."; s.flashErr = true;
                        log(s, "ERREUR 45000 : Stock insuffisant pour ce produit."); }
                    else { s.cart.put(id, q); s.flash = "Ajouté au panier"; s.flashErr = false; }
                }
                case "/remove" -> s.cart.remove(Integer.parseInt(p.get("id")));
                case "/valider" -> {
                    List<CommandeDao.Item> items = new ArrayList<>();
                    s.cart.forEach((id, q) -> items.add(new CommandeDao.Item(id, q)));
                    log(s, "CALL passer_commande(…); -- INSERT commande/concerner, COMMIT, CALL valider_commande(id)");
                    try { cmds.valider(items); s.cart.clear(); log(s, "COMMIT");
                          s.flash = "Commande validée — stock mis à jour"; s.flashErr = false; s.tab = "orders"; }
                    catch (SQLException e) { s.flash = err(e); s.flashErr = true; log(s, "ROLLBACK — " + s.flash); }
                }
                case "/annuler" -> {
                    int id = Integer.parseInt(p.get("id"));
                    try { cmds.annuler(id); log(s, "UPDATE commande SET statut='annulee' …; UPDATE produit SET stock=stock+… -- commande " + id);
                          s.flash = "Commande annulée, stock restitué"; s.flashErr = false; }
                    catch (SQLException e) { s.flash = err(e); s.flashErr = true; }
                }
                case "/creer" -> {
                    String nom = p.getOrDefault("nom", "").trim();
                    double prix;
                    try { prix = Double.parseDouble(p.getOrDefault("prix", "").trim().replace(',', '.')); } catch (NumberFormatException e) { prix = -1; }
                    if (nom.isEmpty() || prix < 0) { s.flash = "Nom et prix valides requis."; s.flashErr = true; break; }
                    try { produits.creer(nom, prix, Integer.parseInt(p.get("cat")));
                          log(s, "INSERT INTO produit (…) VALUES (…, '" + nom.replace("'", "''") + "', " + prix + ", 0, TRUE); -- droit INSERT");
                          s.flash = "Produit créé"; s.flashErr = false; }
                    catch (SQLException e) { s.flash = err(e); s.flashErr = true; log(s, "ERREUR " + e.getErrorCode() + " : " + s.flash); }
                }
                case "/supprimer" -> {
                    int id = Integer.parseInt(p.get("id"));
                    try { produits.supprimer(id);
                          log(s, "DELETE FROM produit WHERE id_produit = " + id + "; -- droit DELETE (admin)");
                          s.flash = "Produit supprimé"; s.flashErr = false; }
                    catch (SQLException e) { s.flash = err(e); s.flashErr = true; log(s, "DELETE FROM produit WHERE id_produit = " + id + "; -- ERREUR " + e.getErrorCode() + " : " + s.flash); }
                }
                case "/entree" -> {
                    int id = Integer.parseInt(p.get("id"));
                    try { produits.entreeStock(id, 10); log(s, "INSERT INTO mouvement_stock (…,'entree',10,…); -- trigger actualiser_stock_mouvement, produit " + id); }
                    catch (SQLException e) { s.flash = err(e); s.flashErr = true; }
                }
                default -> {}
            }
        } catch (SQLException e) { s.flash = err(e); s.flashErr = true; }
    }

    // ---------- rendu ----------
    static String page(Sess s, Map<String, String> q) throws SQLException {
        StringBuilder h = new StringBuilder("<!DOCTYPE html>\n<html lang=\"fr\">\n<head>\n<meta charset=\"utf-8\">\n"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">\n"
            + "<title>LUNÉA — Boutique &amp; base de données</title>\n<style>\n" + CSS + "</style>\n</head>\n<body>\n");
        h.append("<header>\n<div class=\"logo\">LUN<span>É</span>A</div>\n<nav><form method=\"get\" action=\"/\" style=\"display:contents\">");
        int n = s.cart.values().stream().mapToInt(Integer::intValue).sum();
        for (String[] t : TABS.get(s.role))
            h.append("<button name=\"tab\" value=\"").append(t[0]).append("\" class=\"").append(s.tab.equals(t[0]) ? "on" : "").append("\">")
             .append(t[1]).append(t[0].equals("cart") && n > 0 ? " (" + n + ")" : "").append("</button>");
        h.append("</form></nav>\n<div class=\"role\"><form method=\"get\" action=\"/role\" style=\"display:contents\">");
        for (String[] r : new String[][]{{"client","Client"},{"gestionnaire","Gestionnaire"},{"admin","Admin"}})
            h.append("<button name=\"r\" value=\"").append(r[0]).append("\" class=\"").append(s.role.name().equals(r[0]) ? "on" : "").append("\">").append(r[1]).append("</button>");
        h.append("</form></div>\n</header>\n<main id=\"app\">");
        try (Connection c = Db.open(s.role)) {
            h.append(switch (s.tab) {
                case "cart" -> cart(s, c);
                case "orders" -> orders(s, c);
                case "stock" -> stock(s, c);
                case "dash" -> dash(c);
                case "db" -> db(s);
                default -> shop(s, c, q);
            });
        }
        h.append("</main>\n<div id=\"toast\"").append(s.flash != null ? " class=\"on" + (s.flashErr ? " er" : "") + "\"" : "").append(">")
         .append(esc(s.flash)).append("</div>\n</body>\n</html>\n");
        s.flash = null;
        return h.toString();
    }

    static String shop(Sess s, Connection c, Map<String, String> q) throws SQLException {
        ProduitDao d = ProduitDao.of(c);
        List<Categorie> cats = d.categories();
        String cat = q.getOrDefault("cat", "all"), txt = q.getOrDefault("q", "");
        List<Produit> L = d.findAll("all".equals(cat) || cat.isEmpty() ? null : Integer.valueOf(cat), txt);
        Map<Integer, String> cn = new HashMap<>(); cats.forEach(x -> cn.put(x.id(), x.nom()));
        StringBuilder b = new StringBuilder("<h1>La collection</h1><p class=\"sub\">" + L.size()
            + " pièces intemporelles. Lecture seule sur <code>produit</code> pour le rôle client (GRANT SELECT).</p>\n"
            + "<form class=\"bar\" method=\"get\" action=\"/\"><input type=\"hidden\" name=\"tab\" value=\"shop\">"
            + "<input name=\"q\" placeholder=\"Rechercher…\" value=\"" + esc(txt) + "\"><select name=\"cat\"><option value=\"all\">Toutes catégories</option>");
        for (Categorie x : cats) b.append("<option value=\"").append(x.id()).append("\"").append(String.valueOf(x.id()).equals(cat) ? " selected" : "").append(">").append(esc(x.nom())).append("</option>");
        b.append("</select><button class=\"btn o\">Filtrer</button></form>\n<div class=\"grid\" id=\"g\">");
        for (Produit p : L) {
            String nom = cn.getOrDefault(p.cat(), "?");
            b.append("<div class=\"card\"><div class=\"sw\" style=\"background:").append(esc(p.couleur())).append("\">").append(nom.charAt(0))
             .append("</div><div class=\"b\"><small>").append(esc(nom)).append("</small><div>").append(esc(p.nom())).append("</div><div class=\"pr\">")
             .append(FR.format(p.prix())).append("</div><small class=\"").append(p.stock() < 10 ? "er" : "").append("\">")
             .append(p.stock() > 0 ? p.stock() + " en stock" : "Rupture").append("</small>");
            if (s.role == Role.client)
                b.append("<form method=\"post\" action=\"/add\"><input type=\"hidden\" name=\"id\" value=\"").append(p.id())
                 .append("\"><button class=\"btn\" style=\"margin-top:8px\"").append(p.stock() > 0 ? "" : " disabled").append(">Ajouter</button></form>");
            b.append("<form method=\"post\" action=\"/supprimer\"><input type=\"hidden\" name=\"id\" value=\"").append(p.id())
             .append("\"><button class=\"btn o\" style=\"margin-top:8px\">Supprimer</button></form>");
            b.append("</div></div>");
        }
        return b.append("</div>").toString();
    }

    static String cart(Sess s, Connection c) throws SQLException {
        if (s.cart.isEmpty()) return "<h1>Panier</h1><p class=\"sub\">Votre panier est vide.</p>";
        Map<Integer, Produit> P = new HashMap<>(); ProduitDao.of(c).findAll(null, null).forEach(x -> P.put(x.id(), x));
        double t = 0;
        StringBuilder b = new StringBuilder("<h1>Panier</h1><div class=\"wrap\"><table><tr><th>Article</th><th>Qté</th><th>Total</th><th></th></tr>");
        for (var e : s.cart.entrySet()) {
            Produit p = P.get(e.getKey()); t += e.getValue() * p.prix();
            b.append("<tr><td>").append(esc(p.nom())).append("</td><td>").append(e.getValue()).append("</td><td>").append(FR.format(e.getValue() * p.prix()))
             .append("</td><td><form method=\"post\" action=\"/remove\"><input type=\"hidden\" name=\"id\" value=\"").append(p.id())
             .append("\"><button class=\"btn o\">Retirer</button></form></td></tr>");
        }
        double r = CommandeDao.of(c).remise(t);
        return b.append("</table></div>\n<p>Sous-total : ").append(FR.format(t)).append("<br>Remise <code>calculer_remise()</code> : −").append(FR.format(r))
            .append("<br><b>Total : ").append(FR.format(t - r)).append("</b></p>\n<form method=\"post\" action=\"/valider\"><button class=\"btn\">Valider la commande</button></form>").toString();
    }

    static String orders(Sess s, Connection c) throws SQLException {
        boolean cl = s.role == Role.client;
        CommandeDao d = CommandeDao.of(c);
        List<Commande> L = cl ? d.mesCommandes() : d.toutes();
        StringBuilder b = new StringBuilder("<h1>" + (cl ? "Mes commandes" : "Commandes") + "</h1><p class=\"sub\">"
            + (cl ? "Vous ne voyez que vos propres lignes : cloisonnement par <code>mes_commandes()</code> (SQL SECURITY DEFINER)."
                  : "Vue complète en lecture seule pour le gestionnaire.")
            + "</p>\n<div class=\"wrap\"><table><tr><th>N°</th>" + (cl ? "" : "<th>Client</th>") + "<th>Date</th><th>Statut</th><th>Total</th>"
            + (s.role == Role.admin ? "<th></th>" : "") + "</tr>");
        for (Commande o : L) {
            b.append("<tr><td>#").append(o.id()).append("</td>").append(cl ? "" : "<td>" + esc(o.clientNom()) + "</td>")
             .append("<td>").append(o.date()).append("</td><td><span class=\"tag\">").append(o.statut()).append("</span></td><td>").append(FR.format(o.total())).append("</td>");
            if (s.role == Role.admin)
                b.append("<td>").append(o.statut().equals("validee")
                    ? "<form method=\"post\" action=\"/annuler\"><input type=\"hidden\" name=\"id\" value=\"" + o.id() + "\"><button class=\"btn o\">Annuler</button></form>" : "").append("</td>");
            b.append("</tr>");
        }
        if (L.isEmpty()) b.append("<tr><td colspan=5>Aucune commande.</td></tr>");
        return b.append("</table></div>").toString();
    }

    static String stock(Sess s, Connection c) throws SQLException {
        StringBuilder b = new StringBuilder("<h1>Stocks</h1><p class=\"sub\">Le gestionnaire peut modifier <code>produit</code> (SELECT, INSERT, UPDATE) mais pas supprimer : essaie « Supprimer » dans le Catalogue avec chaque rôle pour tester les droits.</p>\n"
            + "<h2>Ajouter un produit</h2><form class=\"bar\" method=\"post\" action=\"/creer\"><input name=\"nom\" placeholder=\"Nom du produit\" required>"
            + "<input name=\"prix\" placeholder=\"Prix (€)\" required><select name=\"cat\">" + catOptions(c) + "</select><button class=\"btn o\">Créer</button></form>\n"
            + "<div class=\"wrap\"><table><tr><th>Produit</th><th>Stock</th><th></th></tr>");
        for (Produit p : ProduitDao.of(c).findAll(null, null))
            b.append("<tr><td>").append(esc(p.nom())).append("</td><td class=\"").append(p.stock() < 10 ? "er" : "").append("\">").append(p.stock())
             .append("</td><td><form method=\"post\" action=\"/entree\"><input type=\"hidden\" name=\"id\" value=\"").append(p.id()).append("\"><button class=\"btn o\">+10 entrée</button></form></td></tr>");
        b.append("</table></div>\n<h2>Mouvements de stock</h2><div class=\"wrap\"><table><tr><th>Produit</th><th>Type</th><th>Qté</th><th>Motif</th></tr>");
        List<Mouvement> M = CommandeDao.of(c).mouvements();
        for (Mouvement m : M) b.append("<tr><td>").append(esc(m.produitNom())).append("</td><td>").append(m.type()).append("</td><td>").append(m.quantite()).append("</td><td>").append(esc(m.motif())).append("</td></tr>");
        if (M.isEmpty()) b.append("<tr><td colspan=4>Aucun mouvement.</td></tr>");
        return b.append("</table></div>").toString();
    }

    static String catOptions(Connection c) throws SQLException {
        StringBuilder o = new StringBuilder();
        for (Categorie x : ProduitDao.of(c).categories()) o.append("<option value=\"").append(x.id()).append("\">").append(esc(x.nom())).append("</option>");
        return o.toString();
    }

    static String dash(Connection c) throws SQLException {
        StatsDao d = StatsDao.of(c); d.refreshVentes();
        Kpis k = d.kpis(); List<VenteCategorie> V = d.ventesParCategorie();
        double mx = Math.max(1, V.stream().mapToDouble(VenteCategorie::ca).max().orElse(1));
        StringBuilder b = new StringBuilder("<h1>Tableau de bord</h1><p class=\"sub\">Indicateurs issus des vues <code>stats_clients</code> et de la vue matérialisée (rafraîchie à chaque lecture dans cette démo).</p>\n"
            + "<div class=\"kpis\"><div class=\"kpi\"><b>" + FR.format(k.ca()) + "</b><span>Chiffre d’affaires</span></div><div class=\"kpi\"><b>" + k.commandes()
            + "</b><span>Commandes valides</span></div><div class=\"kpi\"><b>" + FR.format(k.panierMoyen()) + "</b><span>Panier moyen</span></div><div class=\"kpi\"><b>"
            + k.alertesStock() + "</b><span>Produits en alerte stock</span></div></div>\n<h2>Ventes par catégorie</h2>");
        for (VenteCategorie v : V)
            b.append("<div class=\"row\"><span>").append(esc(v.categorie())).append("</span><i style=\"width:").append(String.format(Locale.ROOT, "%.1f", v.ca() / mx * 100))
             .append("%\"></i><span>").append(FR.format(v.ca())).append("</span></div>");
        b.append("\n<h2>Top clients — stats_clients</h2><div class=\"wrap\"><table><tr><th>Client</th><th>Commandes</th><th>Total dépensé</th></tr>");
        for (ClientStat x : d.statsClients())
            b.append("<tr><td>").append(esc(x.prenom() + " " + x.nom())).append("</td><td>").append(x.commandes()).append("</td><td>").append(FR.format(x.total())).append("</td></tr>");
        return b.append("</table></div>").toString();
    }

    static String db(Sess s) {
        StringBuilder b = new StringBuilder("<h1>Base de données</h1><p class=\"sub\">Tout ce que cette démo met en scène, issu de vos scripts <code>sql/01</code> à <code>06</code> (MySQL 8, base <code>boutique_en_ligne</code>).</p>\n"
            + "<div class=\"note\">Cette page reflète en Java le comportement de vos objets SQL pour la démonstration. Le journal ci-dessous montre l’équivalent SQL de chaque action.</div>\n"
            + "<div class=\"two\"><div><h2>Objets avancés</h2><table><tr><td>Fonction</td><td><code>calculer_remise</code> — 0 / 5 % / 10 %</td></tr><tr><td>Procédure</td><td><code>valider_commande</code> — transaction, ROLLBACK</td></tr><tr><td>Trigger</td><td><code>verifier_stock</code> — BEFORE INSERT</td></tr><tr><td>Vue</td><td><code>stats_clients</code></td></tr><tr><td>Procédure RLS-like</td><td><code>mes_commandes</code></td></tr></table></div>\n"
            + "<div><h2>Matrice des droits</h2><div class=\"wrap\"><table><tr><th>Table</th><th>client</th><th>gestionnaire</th><th>admin</th></tr>");
        for (String[] r : X) b.append("<tr><td>").append(r[0]).append("</td><td>").append(r[1]).append("</td><td>").append(r[2]).append("</td><td>").append(r[3]).append("</td></tr>");
        b.append("</table></div></div></div>\n<h2>Procédure valider_commande</h2><pre>CREATE PROCEDURE valider_commande(IN p_id_commande INT)\nBEGIN\n  DECLARE EXIT HANDLER FOR 3819\n    BEGIN ROLLBACK; SIGNAL SQLSTATE '45000'\n      SET MESSAGE_TEXT='Stock insuffisant pour valider la commande.'; END;\n  START TRANSACTION;\n  SELECT statut INTO v_statut FROM commande WHERE id_commande=p_id_commande FOR UPDATE;\n  UPDATE produit p JOIN ligne_commande l USING(id_produit)\n     SET p.stock = p.stock - l.quantite WHERE l.id_commande=p_id_commande;\n  UPDATE commande SET statut='validee', montant_total=v_montant …;\n  COMMIT;\nEND</pre>\n<h2>Journal SQL en direct</h2><pre class=\"log\">");
        b.append(s.log.isEmpty() ? "-- Interagissez avec la boutique pour voir les requêtes apparaître." : esc(String.join("\n", s.log)));
        return b.append("</pre>").toString();
    }
}
