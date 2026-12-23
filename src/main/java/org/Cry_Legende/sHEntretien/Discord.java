package org.Cry_Legende.sHEntretien;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Envoi d'un message au webhook d'un salon Discord. Aucune mention n'est jamais possible. */
final class Discord {

    private Discord() {
    }

    /** Vrai si une adresse de webhook est configurée. */
    static boolean configure(String url) {
        return url != null && !url.isBlank() && !url.contains("CHANGE_ME");
    }

    /** Message en texte simple. */
    static String texte(String nom, String contenu) {
        return charge(nom, "\"content\":" + json(contenu));
    }

    /** Message en encart : un titre, un corps (4 096 caractères au plus pour Discord) et un pied. */
    static String encart(String nom, String titre, String corps, String pied, int couleur) {
        return charge(nom, "\"embeds\":[{\"title\":" + json(titre) + ",\"description\":" + json(corps) + ",\"color\":" + couleur
                + (pied.isEmpty() ? "" : ",\"footer\":{\"text\":" + json(pied) + "}") + "}]");
    }

    private static String charge(String nom, String contenu) {
        return "{\"username\":" + json(nom) + "," + contenu + ",\"allowed_mentions\":{\"parse\":[]}}";
    }

    /**
     * Envoie et attend la réponse (10 secondes au plus) : à appeler hors du fil principal.
     *
     * @return null si Discord a pris le message, sinon ce qui a empêché l'envoi, sans l'adresse (elle vaut un mot de passe)
     */
    static String envoyer(String url, String charge) {
        HttpRequest requete;
        try {
            requete = HttpRequest.newBuilder(URI.create(url.strip()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(charge))
                    .build();
        } catch (IllegalArgumentException e) {
            return "l'adresse du webhook n'est pas valide";
        }
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            int code = client.send(requete, HttpResponse.BodyHandlers.discarding()).statusCode();
            return code < 300 ? null : "réponse " + code;
        } catch (IOException e) {
            return "injoignable, " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "envoi interrompu";
        }
    }

    static String json(String texte) {
        String valeur = texte == null ? "" : texte;
        StringBuilder sortie = new StringBuilder("\"");
        for (char c : valeur.toCharArray()) {
            switch (c) {
                case '"' -> sortie.append("\\\"");
                case '\\' -> sortie.append("\\\\");
                case '\n' -> sortie.append("\\n");
                case '\r' -> {
                }
                default -> {
                    if (c < 0x20) {
                        sortie.append(String.format("\\u%04x", (int) c));
                    } else {
                        sortie.append(c);
                    }
                }
            }
        }
        return sortie.append('"').toString();
    }
}
