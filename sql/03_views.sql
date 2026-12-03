USE boutique_en_ligne;

CREATE OR REPLACE DEFINER=`boutique_owner`@`localhost` SQL SECURITY DEFINER VIEW stats_clients AS
SELECT cl.id_client, cl.nom, cl.prenom, COUNT(DISTINCT c.id_commande) AS nb_commande, SUM(co.quantite * co.prix_unitaire) AS total_depense FROM clients cl
JOIN commande c ON c.id_client = cl.id_client
JOIN concerner co ON co.id_commande = c.id_commande
WHERE c.statut NOT IN ('panier', 'annulee')
GROUP BY cl.id_client, cl.nom, cl.prenom;

CREATE OR REPLACE DEFINER=`boutique_owner`@`localhost` SQL SECURITY DEFINER VIEW v_kpis AS
SELECT COALESCE(SUM(montant_total),0) AS ca, COUNT(*) AS nb_commandes, COALESCE(AVG(montant_total),0) AS panier_moyen,
       (SELECT COUNT(*) FROM produit WHERE stock < 10) AS alertes_stock
FROM commande WHERE statut NOT IN ('panier','annulee');

CREATE TABLE mv_ventes_categorie (
	id_categorie INT PRIMARY KEY,
	categorie VARCHAR(100) NOT NULL,
	ca DECIMAL(14,2) NOT NULL,
	nb_pieces INT NOT NULL,
	maj DATETIME NOT NULL
) engine = InnoDB;
