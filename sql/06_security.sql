USE boutique_en_ligne;

GRANT ALL PRIVILEGES ON boutique_en_ligne.* TO 'boutique_owner'@'localhost';

CREATE ROLE IF NOT EXISTS 'role_client', 'role_gestionnaire', 'role_admin_app';
GRANT SELECT ON boutique_en_ligne.categorie TO 'role_client';
GRANT SELECT ON boutique_en_ligne.produit TO 'role_client';
GRANT SELECT ON boutique_en_ligne.categorie TO 'role_gestionnaire';
GRANT SELECT, INSERT, UPDATE ON boutique_en_ligne.produit TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.clients TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.commande TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.concerner TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.paiement TO 'role_gestionnaire';
GRANT SELECT, INSERT ON boutique_en_ligne.mouvement_stock TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.stats_clients TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.v_kpis TO 'role_gestionnaire';
GRANT SELECT ON boutique_en_ligne.mv_ventes_categorie TO 'role_gestionnaire';
GRANT EXECUTE ON PROCEDURE boutique_en_ligne.refresh_mv_ventes_categorie TO 'role_gestionnaire';
GRANT EXECUTE ON FUNCTION boutique_en_ligne.calculer_remise TO 'role_gestionnaire';

-- Admin
GRANT SELECT, INSERT, UPDATE, DELETE, EXECUTE ON boutique_en_ligne.* TO 'role_admin_app';

GRANT EXECUTE ON PROCEDURE boutique_en_ligne.mes_commandes TO 'role_client';
GRANT EXECUTE ON PROCEDURE boutique_en_ligne.passer_commande TO 'role_client';
GRANT EXECUTE ON FUNCTION boutique_en_ligne.calculer_remise TO 'role_client';

CREATE USER IF NOT EXISTS 'client1'@'localhost' IDENTIFIED BY '1234';
CREATE USER IF NOT EXISTS 'gestionnaire1'@'localhost' IDENTIFIED BY '1234';
CREATE USER IF NOT EXISTS 'admin1'@'localhost' IDENTIFIED BY '1234';

GRANT 'role_client' TO 'client1'@'localhost';
GRANT 'role_gestionnaire' TO 'gestionnaire1'@'localhost';
GRANT 'role_admin_app' TO 'admin1'@'localhost';

INSERT INTO identite_sql_client (nom_compte, id_client) VALUES ('client1', 1)
ON DUPLICATE KEY UPDATE id_client = VALUES(id_client);

SET DEFAULT ROLE 'role_client' TO 'client1'@'localhost';
SET DEFAULT ROLE 'role_gestionnaire' TO 'gestionnaire1'@'localhost';
SET DEFAULT ROLE 'role_admin_app' TO 'admin1'@'localhost';

SHOW GRANTS FOR 'role_client';
SHOW GRANTS FOR 'role_gestionnaire';
SHOW GRANTS FOR 'role_admin_app';

CALL refresh_mv_ventes_categorie();
