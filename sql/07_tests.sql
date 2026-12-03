USE boutique_en_ligne;

-- Fonction
SELECT calculer_remise(80), calculer_remise(150), calculer_remise(250);

-- Vues
SELECT * FROM stats_clients ORDER BY total_depense DESC LIMIT 5;
SELECT * FROM v_kpis;
SELECT * FROM mv_ventes_categorie;

-- Procédure valider_commande : commande 'panier' de test
INSERT INTO commande (id_client, statut) VALUES (1, 'panier');
SET @c = LAST_INSERT_ID();
INSERT INTO concerner (id_commande, id_produit, quantite, prix_unitaire) VALUES (@c, 1, 1, 58.90);
CALL valider_commande(@c);
SELECT statut, montant_total FROM commande WHERE id_commande = @c;
CALL valider_commande(@c); 

-- Trigger verifier_stock : ERREUR 45000 'Stock insuffisant pour ce produit.'
INSERT INTO commande (id_client, statut) VALUES (1, 'panier');
INSERT INTO concerner (id_commande, id_produit, quantite, prix_unitaire) VALUES (LAST_INSERT_ID(), 1, 999999, 58.90);

-- Trigger actualiser_stock_mouvement : le stock augmente de 10
SELECT stock FROM produit WHERE id_produit = 1;
INSERT INTO mouvement_stock (id_produit, type_mouvement, quantite, motif) VALUES (1, 'entree', 10, 'test');
SELECT stock FROM produit WHERE id_produit = 1;

-- Vue matérialisée
CALL refresh_mv_ventes_categorie();

-- Index justifié
EXPLAIN ANALYZE SELECT statut, COUNT(*) FROM commande WHERE id_client = 1 AND date_commande >= '2026-03-01' GROUP BY statut;
