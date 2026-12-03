package lunea;

import java.sql.*;
import java.util.*;
import lunea.Models.*;

public interface StatsDao {
    Kpis kpis() throws SQLException;                          // vue v_kpis
    List<ClientStat> statsClients() throws SQLException;      // vue stats_clients
    List<VenteCategorie> ventesParCategorie() throws SQLException; // "vue matérialisée"
    void refreshVentes() throws SQLException;                 // CALL refresh_mv_ventes_categorie

    static StatsDao of(Connection c) { return new Jdbc(c); }

    final class Jdbc implements StatsDao {
        private final Connection c;
        Jdbc(Connection c) { this.c = c; }

        public Kpis kpis() throws SQLException {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT ca, nb_commandes, panier_moyen, alertes_stock FROM v_kpis");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new Kpis(rs.getDouble(1), rs.getInt(2), rs.getDouble(3), rs.getInt(4));
            }
        }

        public List<ClientStat> statsClients() throws SQLException {
            var out = new ArrayList<ClientStat>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id_client, prenom, nom, nb_commande, total_depense FROM stats_clients ORDER BY total_depense DESC");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new ClientStat(rs.getInt(1), rs.getString(2), rs.getString(3),
                    rs.getInt(4), rs.getDouble(5)));
            }
            return out;
        }

        public List<VenteCategorie> ventesParCategorie() throws SQLException {
            var out = new ArrayList<VenteCategorie>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT categorie, ca, nb_pieces FROM mv_ventes_categorie ORDER BY id_categorie");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new VenteCategorie(rs.getString(1), rs.getDouble(2), rs.getInt(3)));
            }
            return out;
        }

        public void refreshVentes() throws SQLException {
            try (CallableStatement cs = c.prepareCall("{CALL refresh_mv_ventes_categorie()}")) { cs.execute(); }
        }
    }
}
