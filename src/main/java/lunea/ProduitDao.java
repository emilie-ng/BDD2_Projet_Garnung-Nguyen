package lunea;

import java.sql.*;
import java.util.*;
import lunea.Models.*;

public interface ProduitDao {
    List<Categorie> categories() throws SQLException;
    List<Produit> findAll(Integer cat, String q) throws SQLException;
    void entreeStock(int idProduit, int qte) throws SQLException;   // INSERT mouvement_stock (trigger)
    void creer(String nom, double prix, int idCategorie) throws SQLException;  // INSERT produit (droit INSERT)
    void supprimer(int idProduit) throws SQLException;                          // DELETE produit (droit DELETE : admin seulement)

    String[] PALETTE = {"#2b2b2b","#f1ede6","#7d9bb8","#d9c6a5","#8aa58a","#e2b9b5","#b5b2ab"};

    static ProduitDao of(Connection c) { return new Jdbc(c); }

    final class Jdbc implements ProduitDao {
        private final Connection c;
        Jdbc(Connection c) { this.c = c; }

        public List<Categorie> categories() throws SQLException {
            var out = new ArrayList<Categorie>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id_categorie, nom FROM categorie ORDER BY id_categorie");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Categorie(rs.getInt(1), rs.getString(2)));
            }
            return out;
        }

        public List<Produit> findAll(Integer cat, String q) throws SQLException {
            StringBuilder sql = new StringBuilder(
                "SELECT id_produit, nom, prix, stock, id_categorie FROM produit WHERE actif = TRUE");
            if (cat != null) sql.append(" AND id_categorie = ?");
            if (q != null && !q.isBlank()) sql.append(" AND LOWER(nom) LIKE ?");
            sql.append(" ORDER BY id_produit");
            var out = new ArrayList<Produit>();
            try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
                int i = 1;
                if (cat != null) ps.setInt(i++, cat);
                if (q != null && !q.isBlank()) ps.setString(i, "%" + q.toLowerCase() + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new Produit(rs.getInt(1), rs.getString(2), rs.getDouble(3),
                        rs.getInt(4), rs.getInt(5), PALETTE[rs.getInt(1) % PALETTE.length]));
                }
            }
            return out;
        }

        public void entreeStock(int id, int qte) throws SQLException {
            // le trigger actualiser_stock_mouvement met à jour produit.stock
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO mouvement_stock (id_produit, type_mouvement, quantite, motif) VALUES (?, 'entree', ?, 'Reapprovisionnement')")) {
                ps.setInt(1, id); ps.setInt(2, qte); ps.executeUpdate();
            }
        }

        public void creer(String nom, double prix, int idCategorie) throws SQLException {
            // id_produit n'est pas AUTO_INCREMENT : on prend le prochain identifiant libre (requête paramétrée)
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO produit (id_produit, id_categorie, nom, prix, stock, actif) " +
                    "SELECT COALESCE(MAX(id_produit), 0) + 1, ?, ?, ?, 0, TRUE FROM produit")) {
                ps.setInt(1, idCategorie); ps.setString(2, nom); ps.setBigDecimal(3, new java.math.BigDecimal(prix).setScale(2, java.math.RoundingMode.HALF_UP));
                ps.executeUpdate();
            }
        }

        public void supprimer(int id) throws SQLException {
            // refusé par MySQL (erreur 1142) pour client et gestionnaire : seul role_admin_app a DELETE
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM produit WHERE id_produit = ?")) {
                ps.setInt(1, id);
                if (ps.executeUpdate() == 0) throw new SQLException("Produit introuvable.", "45000");
            }
        }
    }
}
