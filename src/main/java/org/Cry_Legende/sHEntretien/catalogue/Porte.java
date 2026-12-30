package org.Cry_Legende.sHEntretien.catalogue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * L'accès des IA au catalogue : deux adresses, {@code /chercher} et {@code /lire}, ouvertes seulement à la machine elle-même (127.0.0.1) et
 * à qui donne la clé. En lecture seule. Demande en JSON, réponse en texte. Tout se passe sur les deux fils de la porte.
 * <pre>
 * /chercher  demandes (textes), nombre, genres (reglage, doc, commande), serveur
 * /lire      references (textes), max
 * les deux   exclus (motifs de fichiers), joueurs (vrai : la réponse peut être redite à un joueur)
 * </pre>
 */
public final class Porte {

    private static final int DEMANDE_MAX = 64 * 1024;

    private final HttpServer serveur;
    private final ExecutorService fils;
    private final java.util.concurrent.atomic.AtomicLong demandes = new java.util.concurrent.atomic.AtomicLong();
    public final int port;

    /**
     * @param catalogue rend le catalogue en service
     * @throws IOException port déjà pris
     */
    public Porte(int port, String cle, Supplier<Catalogue> catalogue, Logger journal) throws IOException {
        this.port = port;
        byte[] attendue = ("Bearer " + cle).getBytes(StandardCharsets.UTF_8);
        ThreadPoolExecutor p = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64), r -> {
            Thread t = new Thread(r, "SHEntretien-acces-ia");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        }, new ThreadPoolExecutor.DiscardPolicy());
        p.allowCoreThreadTimeOut(true);
        this.fils = p;
        this.serveur = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port), 16);
        serveur.setExecutor(p);
        serveur.createContext("/", x -> {
            try (x) {
                try {
                    traiter(x, attendue, catalogue.get());
                } catch (RuntimeException | StackOverflowError e) {
                    journal.info("Accès des IA : demande refusée (" + e.getClass().getSimpleName() + ")");
                    rendre(x, 400, "Demande illisible.");
                }
            }
        });
        serveur.start();
    }

    private void traiter(HttpExchange x, byte[] attendue, Catalogue c) throws IOException {
        String autorisation = x.getRequestHeaders().getFirst("Authorization");
        if (autorisation == null || !MessageDigest.isEqual(autorisation.getBytes(StandardCharsets.UTF_8), attendue)) {
            rendre(x, 401, "Clé refusée.");
        } else if (c == null || !c.pret()) {
            rendre(x, 503, "Le catalogue se prépare, réessayez dans une minute.");
        } else {
            demandes.incrementAndGet();
            byte[] corps = x.getRequestBody().readNBytes(DEMANDE_MAX);
            repondre(x, c, corps.length == 0 ? new JsonObject() : JsonParser.parseString(new String(corps, StandardCharsets.UTF_8)).getAsJsonObject());
        }
    }

    private static void repondre(HttpExchange x, Catalogue c, JsonObject o) throws IOException {
        switch (x.getRequestURI().getPath()) {
            case "/chercher" -> rendre(x, 200, c.chercher(new Catalogue.Demande(textes(o, "demandes"), nombre(o, "nombre", 10),
                    new LinkedHashSet<>(textes(o, "genres")), o.has("serveur") ? o.get("serveur").getAsString() : "", pour(o))));
            case "/lire" -> {
                List<String> references = textes(o, "references");
                int max = nombre(o, "max", 6000);
                StringBuilder s = new StringBuilder();
                for (String r : references.subList(0, Math.min(8, references.size()))) {
                    s.append(s.isEmpty() ? "" : "\n\n").append(references.size() > 1 ? "### " : "").append(c.lire(r, pour(o), max));
                }
                rendre(x, 200, s.isEmpty() ? "Donnez une référence." : s.toString());
            }
            case "/etat" -> {
                Catalogue.Resume r = c.resume();
                rendre(x, 200, r.plugins() + " plugins, " + r.fichiers() + " fichiers, " + r.entrees() + " entrées, " + r.pages() + " pages, " + r.commandes()
                        + " commandes, " + r.octets() / 1024 / 1024 + " Mo, relu en " + r.duree() + " ms\n" + (r.illisibles().isEmpty() ? "" : "Illisibles : " + r.illisibles() + "\n"));
            }
            default -> rendre(x, 404, "Adresse inconnue.");
        }
    }

    private static Catalogue.Public pour(JsonObject o) {
        return new Catalogue.Public(textes(o, "exclus"), o.has("joueurs") && o.get("joueurs").getAsBoolean());
    }

    private static List<String> textes(JsonObject o, String nom) {
        List<String> l = new ArrayList<>();
        JsonElement e = o.get(nom);
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            a.forEach(x -> {
                String t = x.getAsString().strip();
                if (!t.isEmpty() && l.size() < 200) {
                    l.add(t.length() > 300 ? t.substring(0, 300) : t);
                }
            });
        } else if (e != null && e.isJsonPrimitive() && !e.getAsString().isBlank()) {
            l.add(Catalogue.court(e.getAsString(), 300));
        }
        return l;
    }

    private static int nombre(JsonObject o, String nom, int defaut) {
        return o.has(nom) ? Math.clamp(o.get(nom).getAsInt(), 1, 20_000) : defaut;
    }

    private static void rendre(HttpExchange x, int code, String texte) throws IOException {
        byte[] b = texte.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        x.sendResponseHeaders(code, b.length);
        x.getResponseBody().write(b);
    }

    /** Demandes reçues depuis l'ouverture. */
    public long demandes() {
        return demandes.get();
    }

    public void fermer() {
        serveur.stop(0);
        fils.shutdownNow();
    }
}
