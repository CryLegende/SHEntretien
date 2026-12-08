package org.Cry_Legende.sHEntretien;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Fichiers de progrès des joueurs (players/advancements/&lt;uuid&gt;.json) écrits par une ancienne version du jeu :
 * le serveur les remet au format actuel sur le thread principal à l'arrivée du joueur, ce qui fige le tick. Ici, un
 * thread de fond les convertit tous une fois, avec la même conversion que le jeu, et la connexion d'un joueur dont le
 * fichier n'est pas encore passé le convertit avant que le serveur ne le lise. Un fichier déjà au format actuel n'est
 * pas réécrit.
 */
final class ConversionProgres implements Listener {

    private static final int VERSION_PAR_DEFAUT = 1343;

    private final JavaPlugin plugin;
    private final Path dossier;
    private final int versionActuelle;
    private final Object correcteur;
    private final Object typeProgres;
    private final Method mettreAJour;
    private final java.lang.reflect.Constructor<?> dynamique;
    private final Object opsJson;
    private final Method valeur;
    /** Joueurs arrivés depuis le démarrage : leur fichier appartient au serveur, le thread de fond n'y touche plus. */
    private final Set<UUID> arrives = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Object> verrous = new ConcurrentHashMap<>();
    private final Gson gson = new Gson();
    private volatile boolean arret;
    private volatile String bilan = "pas encore faite";
    private Thread fil;

    private ConversionProgres(JavaPlugin plugin, Path dossier) throws ReflectiveOperationException {
        this.plugin = plugin;
        this.dossier = dossier;
        Object unsafe = Bukkit.class.getMethod("getUnsafe").invoke(null);
        this.versionActuelle = (int) unsafe.getClass().getMethod("getDataVersion").invoke(unsafe);
        this.correcteur = Class.forName("net.minecraft.util.datafix.DataFixers").getMethod("getDataFixer").invoke(null);
        Class<?> types = Class.forName("net.minecraft.util.datafix.DataFixTypes");
        this.typeProgres = types.getField("ADVANCEMENTS").get(null);
        Class<?> classeDynamique = Class.forName("com.mojang.serialization.Dynamic");
        Class<?> classeOps = Class.forName("com.mojang.serialization.DynamicOps");
        this.mettreAJour = types.getMethod("updateToCurrentVersion", Class.forName("com.mojang.datafixers.DataFixer"), classeDynamique, int.class);
        this.dynamique = classeDynamique.getConstructor(classeOps, Object.class);
        this.opsJson = Class.forName("com.mojang.serialization.JsonOps").getField("INSTANCE").get(null);
        this.valeur = classeDynamique.getMethod("getValue");
    }

    /** Null quand le jeu n'offre pas la conversion (raison dans le journal). */
    static ConversionProgres demarrer(JavaPlugin plugin) {
        if (Bukkit.getWorlds().isEmpty()) {
            return null;
        }
        // le dossier du monde principal peut être celui d'une dimension : les joueurs sont à la racine, près de level.dat
        Path racine = Bukkit.getWorlds().get(0).getWorldFolder().toPath().toAbsolutePath();
        while (racine != null && !Files.isRegularFile(racine.resolve("level.dat"))) {
            racine = racine.getParent();
        }
        Path dossier = racine == null ? null : racine.resolve("players").resolve("advancements");
        if (dossier == null || !Files.isDirectory(dossier)) {
            plugin.getLogger().info("Progrès des joueurs : aucun dossier players/advancements, rien à convertir");
            return null;
        }
        ConversionProgres conversion;
        try {
            conversion = new ConversionProgres(plugin, dossier);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Progrès des joueurs : conversion indisponible sur cette version du serveur (" + e + ")");
            return null;
        }
        for (Player joueur : Bukkit.getOnlinePlayers()) {
            conversion.arrives.add(joueur.getUniqueId());
        }
        Bukkit.getPluginManager().registerEvents(conversion, plugin);
        conversion.fil = new Thread(conversion::tout, "SHEntretien-progres");
        conversion.fil.setDaemon(true);
        conversion.fil.setPriority(Thread.MIN_PRIORITY);
        conversion.fil.start();
        return conversion;
    }

    void arreter() {
        this.arret = true;
        HandlerList.unregisterAll(this);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void avantConnexion(AsyncPlayerPreLoginEvent event) {
        UUID id = event.getUniqueId();
        synchronized (verrou(id)) {
            this.arrives.add(id);
            convertir(this.dossier.resolve(id + ".json"));
        }
    }

    private Object verrou(UUID id) {
        return this.verrous.computeIfAbsent(id, cle -> new Object());
    }

    private void tout() {
        long debut = System.currentTimeMillis();
        List<Path> fichiers = new ArrayList<>();
        try (DirectoryStream<Path> liste = Files.newDirectoryStream(this.dossier, "*.json")) {
            liste.forEach(fichiers::add);
        } catch (IOException e) {
            this.bilan = "pas faite : " + e.getMessage();
            this.plugin.getLogger().warning("Progrès des joueurs : " + this.bilan);
            return;
        }
        int convertis = 0;
        int erreurs = 0;
        for (Path fichier : fichiers) {
            if (this.arret) {
                this.bilan = convertis + " fichiers convertis, arrêtée avant la fin (arrêt du plugin)";
                return;
            }
            UUID id = uuid(fichier);
            if (id == null) {
                continue;
            }
            synchronized (verrou(id)) {
                if (this.arrives.contains(id)) {
                    continue;
                }
                Resultat r = convertir(fichier);
                if (r == Resultat.CONVERTI) {
                    convertis++;
                } else if (r == Resultat.ERREUR) {
                    erreurs++;
                }
            }
        }
        this.bilan = convertis + " fichiers convertis au format actuel en " + (System.currentTimeMillis() - debut) / 1000 + " s sur "
                + fichiers.size() + (erreurs > 0 ? ", " + erreurs + " illisibles laissés tels quels" : "");
        this.plugin.getLogger().info("Progrès des joueurs : " + this.bilan);
    }

    private enum Resultat { A_JOUR, CONVERTI, ERREUR }

    private Resultat convertir(Path fichier) {
        if (!Files.isRegularFile(fichier)) {
            return Resultat.A_JOUR;
        }
        try {
            JsonElement lu = JsonParser.parseString(Files.readString(fichier, StandardCharsets.UTF_8));
            if (!lu.isJsonObject()) {
                return Resultat.ERREUR;
            }
            JsonObject objet = lu.getAsJsonObject();
            JsonElement version = objet.get("DataVersion");
            int depuis = version != null && version.isJsonPrimitive() ? version.getAsInt() : VERSION_PAR_DEFAUT;
            if (depuis >= this.versionActuelle) {
                return Resultat.A_JOUR;
            }
            objet.remove("DataVersion");
            Object entree = this.dynamique.newInstance(this.opsJson, objet);
            Object sortie = this.mettreAJour.invoke(this.typeProgres, this.correcteur, entree, depuis);
            JsonElement converti = (JsonElement) this.valeur.invoke(sortie);
            if (!converti.isJsonObject()) {
                return Resultat.ERREUR;
            }
            JsonObject resultat = converti.getAsJsonObject();
            resultat.addProperty("DataVersion", this.versionActuelle);
            Path provisoire = fichier.resolveSibling(fichier.getFileName() + ".conversion");
            try {
                Files.writeString(provisoire, this.gson.toJson(resultat), StandardCharsets.UTF_8);
                Files.move(provisoire, fichier, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(provisoire);
            }
            return Resultat.CONVERTI;
        } catch (Exception e) {
            this.plugin.getLogger().log(Level.WARNING, "Progrès des joueurs : " + fichier.getFileName() + " laissé tel quel (" + e + ")");
            return Resultat.ERREUR;
        }
    }

    private static UUID uuid(Path fichier) {
        String nom = fichier.getFileName().toString();
        try {
            return UUID.fromString(nom.substring(0, nom.length() - ".json".length()));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
