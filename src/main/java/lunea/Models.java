package lunea;

public final class Models {
    public record Categorie(int id, String nom) {}
    public record Produit(int id, String nom, double prix, int stock, int cat, String couleur) {}
    public record Commande(int id, int client, String clientNom, String date, String statut, double total) {}
    public record Mouvement(int id, int produit, String produitNom, String type, int quantite, String motif, String date) {}
    public record Kpis(double ca, int commandes, double panierMoyen, int alertesStock) {}
    public record VenteCategorie(String categorie, double ca, int pieces) {}
    public record ClientStat(int id, String prenom, String nom, int commandes, double total) {}
}
