delimiter //
CREATE FUNCTION calculer_remise(p_montant DECIMAL(12,2))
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
CREATE PROCEDURE valider_commande(IN p_id_commande INT)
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
    SELECT statut INTO v_statut FROM commande
    WHERE id_commande = p_id_commande
    FOR UPDATE;

    IF v_statut IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Commande inexistante.';
    ELSEIF v_statut <> 'panier' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'La commande ne peut pas etre validee.';
    END IF;

    -- On calcule le total
    SELECT SUM(quantite * prix_unitaire) INTO v_montant FROM ligne_commande
    WHERE id_commande = p_id_commande;

    IF v_montant IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Impossible de valider une commande vide.';
    END IF;

    -- On retire les quantités commandées du stock
    UPDATE produit p
    JOIN ligne_commande l ON l.id_produit = p.id_produit
    SET p.stock = p.stock - l.quantite
    WHERE l.id_commande = p_id_commande;

    -- On valide la commande
    UPDATE commande
    SET statut = 'validee', montant_total = v_montant
    WHERE id_commande = p_id_commande;

    COMMIT;
END;
//
delimiter ;
