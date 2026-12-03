package lunea;

import com.google.gson.Gson;
import java.sql.*;
import java.util.*;
import lunea.Models.*;

public interface CommandeDao {
    record Item(int id, int q) {}

    int valider(List<Item> items) throws SQLException;                    // CALL passer_commande (client identifié par son compte MySQL)
    List<Commande> mesCommandes() throws SQLException;                        // CALL mes_commandes
    List<Commande> toutes() throws SQLException;                          // gestionnaire / admin
    void annuler(int idCommande) throws SQLException;                     // UPDATE commande + restitution du stock (transaction)
    List<Mouvement> mouvements() throws SQLException;
    double remise(double montant) throws SQLException;                    // fonction calculer_remise

    static CommandeDao of(Connection c) { return new Jdbc(c); }

    final class Jdbc implements CommandeDao {
        private final Connection c;
        Jdbc(Connection c) { this.c = c; }

        public int valider(List<Item> items) throws SQLException {
            // Le paramètre OUT est récupéré via une variable de session : le pilote n'a pas besoin de lire
            // les métadonnées de la procédure (impossible avec les droits limités du rôle client).
            try (PreparedStatement ps = c.prepareStatement("CALL passer_commande(?, @id_commande)")) {
                ps.setString(1, new Gson().toJson(items));
                ps.execute();
            }
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT @id_commande")) {
                rs.next();
                return rs.getInt(1);
            }
        }

        public List<Commande> mesCommandes() throws SQLException {
            var out = new ArrayList<Commande>();
            try (CallableStatement cs = c.prepareCall("{CALL mes_commandes()}")) {
                try (ResultSet rs = cs.executeQuery()) {
                    while (rs.next()) out.add(new Commande(rs.getInt(1), 0, null,
                            rs.getString(2).substring(0, 10), rs.getString(3), rs.getDouble(4)));
                }
            }
            return out;
        }

        public List<Commande> toutes() throws SQLException {
            var out = new ArrayList<Commande>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT c.id_commande, c.id_client, CONCAT(cl.prenom, ' ', cl.nom), DATE_FORMAT(c.date_commande, '%Y-%m-%d'), c.statut, c.montant_total " +
                            "FROM commande c JOIN clients cl ON cl.id_client = c.id_client ORDER BY c.id_commande DESC LIMIT 200");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Commande(rs.getInt(1), rs.getInt(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getDouble(6)));
            }
            return out;
        }

        public void annuler(int id) throws SQLException {
            c.setAutoCommit(false);
            try {
                String statut = null;
                try (PreparedStatement ps = c.prepareStatement("SELECT statut FROM commande WHERE id_commande = ? FOR UPDATE")) {
                    ps.setInt(1, id);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) statut = rs.getString(1); }
                }
                if (!"validee".equals(statut)) throw new SQLException("Seule une commande validée peut être annulée.", "45000");
                try (PreparedStatement ps = c.prepareStatement("UPDATE commande SET statut = 'annulee' WHERE id_commande = ?")) {
                    ps.setInt(1, id); ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE produit p JOIN concerner co ON co.id_produit = p.id_produit SET p.stock = p.stock + co.quantite WHERE co.id_commande = ?")) {
                    ps.setInt(1, id); ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }

        public List<Mouvement> mouvements() throws SQLException {
            var out = new ArrayList<Mouvement>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT m.id_mouvement, m.id_produit, p.nom, m.type_mouvement, m.quantite, m.motif, m.date_mouvement " +
                            "FROM mouvement_stock m JOIN produit p ON p.id_produit = m.id_produit " +
                            "ORDER BY m.id_mouvement DESC LIMIT 100");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Mouvement(rs.getInt(1), rs.getInt(2), rs.getString(3),
                        rs.getString(4), rs.getInt(5), rs.getString(6), rs.getString(7)));
            }
            return out;
        }

        public double remise(double montant) throws SQLException {
            try (PreparedStatement ps = c.prepareStatement("SELECT calculer_remise(?)")) {
                ps.setDouble(1, montant);
                try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getDouble(1); }
            }
        }
    }
}
