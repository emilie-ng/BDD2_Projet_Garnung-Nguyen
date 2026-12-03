# LUNÉA — Backend Java (JDK 17 + Maven + MySQL 8)

## Installation
1. MySQL Workbench : exécuter `sql/01` → `sql/07` dans l'ordre (compte root, une seule fois).
   Pour l'EVENT de rafraîchissement : `SET GLOBAL event_scheduler = ON;`
2. `mvn compile exec:java` → API sur http://localhost:8080/api
   (variables optionnelles : `DB_URL`, `PWD_CLIENT`, `PWD_GESTIONNAIRE`, `PWD_ADMIN`, `PORT`)

## Comptes de test (jamais root, ni le propriétaire verrouillé `boutique_owner`)
| Rôle | Compte MySQL | Mot de passe |
|---|---|---|
| client (= client n°1, Emma Martin) | client1 | 1234 |
| gestionnaire | gestionnaire1 | 1234 |
| admin | admin1 | 1234 |

Mot de passe modifiable via la variable `DB_PWD`. Le client est identifié par son compte MySQL (table `identite_sql_client`).

## API (en-têtes : `X-Role`)
| Route | Rôles | Objet SQL |
|---|---|---|
| GET /api/categories, /api/produits?cat=&q= | tous | tables |
| GET /api/remise?montant= | tous | fonction `calculer_remise` |
| POST /api/commandes `{"items":[{"id":1,"q":2}]}` | client | `passer_commande` → `valider_commande` + trigger `verifier_stock` |
| GET /api/commandes | client: ses commandes (`mes_commandes()`) ; autres: toutes | |
| POST /api/commandes/{id}/annuler | admin | transaction SQL dans le DAO |
| POST /api/produits/{id}/stock `{"quantite":10}` | gestionnaire, admin | INSERT `mouvement_stock` + trigger |
| GET /api/mouvements | gestionnaire, admin | |
| GET /api/dashboard | gestionnaire, admin | vues `v_kpis`, `stats_clients`, table-cache `mv_ventes_categorie` |

Erreurs : 409 = règle métier (ex. « Stock insuffisant pour ce produit. »), 403 = droit refusé, 400/401.

## Adaptations MySQL (vs PostgreSQL du sujet)
MySQL n'a ni RLS ni vue matérialisée : RLS remplacée par la procédure `mes_commandes` (client sans accès direct
à `commande`), vue matérialisée par la table `mv_ventes_categorie` + procédure de refresh + EVENT horaire.
Auth simplifiée (en-têtes) : démo uniquement.
