USE boutique_en_ligne;

delimiter //
CREATE DEFINER=`boutique_owner`@`localhost` FUNCTION calculer_remise(p_montant DECIMAL(12,2))
RETURNS DECIMAL(12,2) DETERMINISTIC
BEGIN
    IF p_montant < 100 THEN
        RETURN 0;
    ELSEIF p_montant < 200 THEN
        RETURN p_montant * 0.05;
    ELSE
        RETURN p_montant * 0.10;
	END IF;
END;
//
delimiter ;

delimiter //
CREATE DEFINER=`boutique_owner`@`localhost` PROCEDURE valider_commande(IN p_id_commande INT)
BEGIN
    DECLARE v_statut VARCHAR(25);
    DECLARE v_montant DECIMAL(12,2);

    -- Stock insuffisant donc la contrainte CHECK refuse la mise à jour
    DECLARE EXIT HANDLER FOR 3819
    BEGIN
        ROLLBACK;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stock insuffisant pour valider la commande.';
    END;

    -- Toute autre erreur, on annule tout et on la renvoie telle quelle
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;

    -- On regarde si la commande est encore dans le panier
    SELECT statut INTO v_statut
    FROM commande
    WHERE id_commande = p_id_commande
    FOR UPDATE;

    IF v_statut IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Commande inexistante.';
    ELSEIF v_statut <> 'panier' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'La commande ne peut pas etre validee.';
    END IF;

    -- On calcule le total
    SELECT SUM(quantite * prix_unitaire) INTO v_montant FROM concerner
    WHERE id_commande = p_id_commande;

    IF v_montant IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Impossible de valider une commande vide.';
    END IF;

    -- On retire les quantités commandées du stock
    UPDATE produit p
    JOIN concerner l ON l.id_produit = p.id_produit
    SET p.stock = p.stock - l.quantite
    WHERE l.id_commande = p_id_commande;

    -- On valide la commande
    UPDATE commande
    SET statut = 'validee', montant_total = v_montant - calculer_remise(v_montant)
    WHERE id_commande = p_id_commande;

    COMMIT;
END;
//
delimiter ;

delimiter //
CREATE DEFINER=`boutique_owner`@`localhost` PROCEDURE passer_commande(IN p_items JSON, OUT p_id_commande INT)
BEGIN
    DECLARE v_id_client INT DEFAULT NULL;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    SELECT id_client INTO v_id_client FROM identite_sql_client
    WHERE nom_compte = SUBSTRING_INDEX(USER(), '@', 1);
    IF v_id_client IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Compte client non associe';
    END IF;
    IF p_items IS NULL OR JSON_LENGTH(p_items) = 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Panier vide.';
    END IF;

    START TRANSACTION;
    INSERT INTO commande (id_client, statut) VALUES (v_id_client, 'panier');
    SET p_id_commande = LAST_INSERT_ID();
    INSERT INTO concerner (id_commande, id_produit, quantite, prix_unitaire)   -- trigger verifier_stock
        SELECT p_id_commande, j.id, j.q, p.prix
        FROM JSON_TABLE(p_items, '$[*]' COLUMNS (id INT PATH '$.id', q INT PATH '$.q')) j
        JOIN produit p ON p.id_produit = j.id;
    COMMIT;

    CALL valider_commande(p_id_commande);
END;
//
delimiter ;

delimiter //
CREATE DEFINER=`boutique_owner`@`localhost` PROCEDURE mes_commandes()
SQL SECURITY DEFINER
BEGIN
    DECLARE v_id_client INT DEFAULT NULL;
    DECLARE v_compte VARCHAR(100);
    SET v_compte = SUBSTRING_INDEX(USER(), '@', 1);
    SELECT id_client INTO v_id_client
      FROM identite_sql_client
     WHERE nom_compte = v_compte;
    IF v_id_client IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Compte client non associe';
    END IF;
    SELECT id_commande, date_commande, statut, montant_total
      FROM commande
     WHERE id_client = v_id_client
     ORDER BY date_commande DESC;
END;
//
delimiter ;

-- Rafraîchissement complet de la vue matérialisée
delimiter //
CREATE DEFINER=`boutique_owner`@`localhost` PROCEDURE refresh_mv_ventes_categorie()
BEGIN
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;
    START TRANSACTION;
    DELETE FROM mv_ventes_categorie;
    INSERT INTO mv_ventes_categorie
        SELECT ca.id_categorie, ca.nom, COALESCE(SUM(co.quantite * co.prix_unitaire), 0), COALESCE(SUM(co.quantite), 0), NOW()
        FROM categorie ca
        LEFT JOIN produit p ON p.id_categorie = ca.id_categorie
        LEFT JOIN concerner co ON co.id_produit = p.id_produit
        LEFT JOIN commande c ON c.id_commande = co.id_commande AND c.statut NOT IN ('panier','annulee')
        GROUP BY ca.id_categorie, ca.nom;
    COMMIT;
END;
//
delimiter ;

CREATE DEFINER=`boutique_owner`@`localhost` EVENT ev_refresh_mv ON SCHEDULE EVERY 1 HOUR DO CALL refresh_mv_ventes_categorie();
