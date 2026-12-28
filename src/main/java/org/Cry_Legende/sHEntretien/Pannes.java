package org.Cry_Legende.sHEntretien;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Les erreurs de la console déjà vues, et ce qu'il faut en dire : une erreur nouvelle est signalée une seule fois, avec les
 * autres nouvelles du moment. Une erreur déjà dite redevient à dire quand elle revient après une mise à jour de son plugin,
 * ou après plusieurs jours sans elle. Ne touche ni le serveur, ni un fichier, ni le réseau ; l'heure est donnée par celui qui
 * appelle. Chaque méthode peut être appelée de n'importe quel fil.
 */
final class Pannes {

    /**
     * Ce qui est à dire au staff.
     *
     * @param nouvelles erreurs pas encore signalées, dans l'ordre où elles sont arrivées
     * @param apprises  à la fin de l'apprentissage, le nombre d'erreurs déjà connues ; -1 sinon
     */
    record Avis(List<Panne> nouvelles, int apprises) {
    }

    private static final long MINUTE = 60_000;

    private volatile ReglagesPannes reglages;
    /** Par clé, dans l'ordre d'arrivée. */
    private final Map<String, Panne> connues = new LinkedHashMap<>();
    private int suivant = 1;
    /** Première mise en route de l'alerte. */
    private long debut;
    /** La fin de l'apprentissage a été dite. */
    private boolean appris;
    private long dernierEnvoi;
    /** Arrivée de la première erreur pas encore signalée, 0 s'il n'y en a pas. */
    private long premiereNouveaute;
    /** Retour de la première erreur connue à redire, 0 s'il n'y en a pas : elles sont réunies plus longtemps. */
    private long premierRetour;
    /** Rien ne part avant : serveur qui démarre, ou Discord qui n'a pas répondu. */
    private long pasAvant = Long.MAX_VALUE;
    private boolean change;

    /** Une mémoire vide : l'apprentissage commence maintenant. */
    Pannes(ReglagesPannes reglages, long maintenant) {
        this.reglages = reglages;
        this.debut = maintenant;
        this.appris = reglages.apprentissage() == 0;
    }

    void regler(ReglagesPannes nouveaux) {
        this.reglages = nouveaux;
    }

    /** Le serveur vient de démarrer : les erreurs du démarrage ont encore un moment pour arriver toutes. */
    synchronized void demarre(long maintenant) {
        pasAvant = maintenant + reglages.apresDemarrage();
    }

    /** Compte une panne à signaler ; vrai si elle est nouvelle ou à redire. */
    synchronized boolean noter(LecteurPannes.Lecture l, long maintenant) {
        return noter(l, maintenant, "");
    }

    /**
     * Compte une panne.
     *
     * @param ecart pourquoi cette ligne reste sans carte ({@link Ecarts#raison}), vide sinon. Arrivée plus tard sans raison,
     *              la même erreur part comme une nouvelle. Une erreur passagère qui insiste perd sa raison
     * @return vrai si la mémoire est à écrire sans attendre
     */
    synchronized boolean noter(LecteurPannes.Lecture l, long maintenant, String ecart) {
        Panne p = connues.get(l.cle());
        if (p == null && l.autreCle() != null) {
            p = connues.get(l.autreCle());
        }
        if (p != null && oubliable(p, maintenant)) {
            connues.remove(p.cle);
            p = null;
        }
        boolean nouvelle = p == null;
        if (nouvelle) {
            p = new Panne(suivant++, l.cle(), maintenant);
        }
        if (ecart.equals(Ecarts.PASSAGERE) && insiste(p, maintenant)) {
            ecart = "";
        }
        boolean sortie = !nouvelle && ecart.isEmpty() && !p.ecartee.isEmpty();
        if (sortie) {
            p.ecartee = "";
            if (!p.dite && !p.ignoree && premiereNouveaute == 0) {
                premiereNouveaute = maintenant;
            }
        }
        boolean revenue = !nouvelle && ecart.isEmpty() && revenir(p, l.origine().version(), maintenant);
        if (nouvelle) {
            p.plugin = l.origine().plugin();
            p.exception = l.exception();
            p.ligne = l.texte();
            p.ecartee = ecart;
            p.dite = apprend(maintenant);
            p.versionDite = p.dite ? l.origine().version() : "";
            if (!p.dite && ecart.isEmpty() && premiereNouveaute == 0) {
                premiereNouveaute = maintenant;
            }
        }
        if (nouvelle || !p.version.equals(l.origine().version())) {
            p.version = l.origine().version();
            p.endroit = l.endroit();
            p.pile = l.pile();
        }
        p.derniere = maintenant;
        p.nombre++;
        change = true;
        if (nouvelle) {
            connues.put(p.cle, p);
            borner();
        }
        return nouvelle || revenue || sortie;
    }

    /** Un service extérieur ne répond toujours pas : l'erreur est arrivée à assez de minutes différentes (pannes.passageres). */
    private boolean insiste(Panne p, long maintenant) {
        p.passages.removeIf(instant -> instant <= maintenant - reglages.passageresDuree());
        if (p.passages.isEmpty() || maintenant - p.passages.getLast() >= MINUTE) {
            p.passages.add(maintenant);
        }
        return p.passages.size() >= reglages.passageresFois();
    }

    /** Une erreur déjà dite qui est de nouveau à dire. Pendant l'apprentissage, elle est seulement retenue. */
    private boolean revenir(Panne p, String version, long maintenant) {
        if (!p.dite || p.ignoree) {
            return false;
        }
        String raison = "";
        String de = "";
        int silence = reglages.silenceJours();
        long jours = jour(maintenant) - jour(p.derniere) - 1;
        if (!p.versionDite.isEmpty() && !version.isEmpty() && !p.versionDite.equals(version)) {
            raison = "version";
            de = p.versionDite;
        } else if (silence > 0 && jours >= silence) {
            raison = "silence";
            de = String.valueOf(jours);
        }
        if (raison.isEmpty()) {
            return false;
        }
        if (apprend(maintenant)) {
            p.versionDite = version;
            return false;
        }
        p.dite = false;
        p.revient = raison;
        p.revientDe = de;
        if (premierRetour == 0) {
            premierRetour = maintenant;
        }
        return true;
    }

    /** Le jour du calendrier : « sept jours pleins sans elle » ne compte ni le jour où elle a été vue, ni celui où elle revient. */
    private static long jour(long instant) {
        return Instant.ofEpochMilli(instant).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay();
    }

    private boolean oubliable(Panne p, long maintenant) {
        return !p.ignoree && maintenant - p.derniere > reglages.oublier();
    }

    /** Mémoire pleine : la plus anciennement vue part, de préférence une qui a déjà été signalée. */
    private void borner() {
        if (connues.size() > reglages.memoireMax()) {
            connues.values().stream()
                    .min(Comparator.comparing((Panne p) -> p.ignoree || !p.dite && p.ecartee.isEmpty()).thenComparingLong(p -> p.derniere))
                    .ifPresent(p -> connues.remove(p.cle));
        }
    }

    /** Oublie les pannes qui ne sont plus arrivées depuis pannes.oublier-jours ; celles que le staff ignore restent. */
    synchronized void oublier(long maintenant) {
        change |= connues.values().removeIf(p -> oubliable(p, maintenant));
    }

    private boolean apprend(long maintenant) {
        return !appris && maintenant < debut + reglages.apprentissage();
    }

    /** Fin de l'apprentissage en cours, 0 s'il est fini. */
    synchronized long finApprentissage(long maintenant) {
        return apprend(maintenant) ? debut + reglages.apprentissage() : 0;
    }

    /** Ce qu'il y a à dire maintenant ; null s'il n'y a rien de neuf, ou si c'est trop tôt. */
    synchronized Avis aDire(long maintenant) {
        if (maintenant < pasAvant || maintenant < dernierEnvoi + reglages.intervalle()) {
            return null;
        }
        if (!appris && !apprend(maintenant)) {
            return new Avis(List.of(), (int) connues.values().stream().filter(p -> p.dite).count());
        }
        boolean neuves = premiereNouveaute != 0 && maintenant >= premiereNouveaute + reglages.regrouper();
        boolean revenues = premierRetour != 0 && maintenant >= premierRetour + reglages.regrouperRetours();
        if (!neuves && !revenues) {
            return null;
        }
        // les jamais vues d'abord : ce sont elles qu'il faut lire quand le message déborde
        List<Panne> nouvelles = connues.values().stream().filter(p -> !p.dite && !p.ignoree && p.ecartee.isEmpty())
                .sorted(Comparator.comparing((Panne p) -> !p.revient.isEmpty())).map(Panne::copie).toList();
        if (nouvelles.isEmpty()) {
            premiereNouveaute = 0;
            premierRetour = 0;
            return null;
        }
        return new Avis(nouvelles, -1);
    }

    /** Vrai tant qu'une erreur attend d'être signalée. */
    synchronized boolean attend() {
        return premiereNouveaute != 0 || premierRetour != 0;
    }

    /**
     * L'avis est dit.
     *
     * @param envoye vrai si un message est parti : le suivant attend pannes.intervalle-minutes
     */
    synchronized void dit(Avis avis, boolean envoye, long maintenant) {
        if (avis.apprises() >= 0) {
            appris = true;
        }
        Set<String> cles = avis.nouvelles().stream().map(p -> p.cle).collect(Collectors.toSet());
        premiereNouveaute = 0;
        premierRetour = 0;
        for (Panne p : connues.values()) {
            if (cles.contains(p.cle)) {
                p.dite = true;
                p.versionDite = p.version;
                p.revient = "";
                p.revientDe = "";
            }
            attendre(p);
        }
        if (envoye) {
            dernierEnvoi = maintenant;
        }
        change = true;
    }

    /** L'envoi a raté : rien ne part avant ce moment, et rien n'est perdu. */
    synchronized void reporter(long jusqua) {
        pasAvant = jusqua;
    }

    synchronized int nombre() {
        return connues.size();
    }

    /** Les dernières erreurs arrivées, la plus récente d'abord. */
    synchronized List<Panne> dernieres(int nombre) {
        return connues.values().stream().sorted(Comparator.comparingLong((Panne p) -> p.derniere).reversed())
                .limit(nombre).map(Panne::copie).toList();
    }

    /** L'erreur de ce numéro, null s'il n'y en a pas. */
    synchronized Panne numero(int numero) {
        return connues.values().stream().filter(p -> p.numero == numero).findFirst().map(Panne::copie).orElse(null);
    }

    /** Ignore cette erreur, ou la surveille de nouveau si elle l'était déjà ; null si le numéro n'existe pas. */
    synchronized Panne ignorer(int numero) {
        for (Panne p : connues.values()) {
            if (p.numero == numero) {
                p.ignoree = !p.ignoree;
                // reprise en surveillance, elle reste connue : seule une erreur nouvelle se signale
                p.dite = true;
                p.versionDite = p.version;
                p.revient = "";
                p.revientDe = "";
                change = true;
                return p.copie();
            }
        }
        return null;
    }

    private void attendre(Panne p) {
        if (p.dite || p.ignoree || !p.ecartee.isEmpty()) {
            return;
        }
        if (p.revient.isEmpty()) {
            if (premiereNouveaute == 0) {
                premiereNouveaute = p.premiere;
            }
        } else if (premierRetour == 0) {
            premierRetour = p.derniere;
        }
    }

    // ------------------------------------------------------------------ mémoire

    /** Vrai une seule fois après un changement : la mémoire est à écrire. */
    synchronized boolean aEcrire() {
        boolean oui = change;
        change = false;
        return oui;
    }

    /** L'écriture a raté : elle reste à faire. */
    synchronized void ecritureRatee() {
        change = true;
    }

    /** Le contenu de pannes.yml. */
    String ecrire() {
        YamlConfiguration y = new YamlConfiguration();
        List<Panne> pannes;
        synchronized (this) {
            y.set("debut", debut);
            y.set("appris", appris);
            y.set("suivant", suivant);
            y.set("dernier-envoi", dernierEnvoi);
            pannes = connues.values().stream().map(Panne::copie).toList();
        }
        y.options().setHeader(List.of("Erreurs de la console déjà vues, écrites par SHEntretien (/shentretien pannes). Ne pas modifier.",
                "Supprimer ce fichier fait recommencer l'apprentissage."));
        for (Panne p : pannes) {
            ConfigurationSection s = y.createSection("pannes." + p.numero);
            s.set("cle", p.cle);
            s.set("plugin", p.plugin);
            s.set("version", p.version);
            s.set("exception", p.exception);
            s.set("ligne", p.ligne);
            s.set("endroit", p.endroit);
            s.set("pile", p.pile);
            s.set("premiere", p.premiere);
            s.set("derniere", p.derniere);
            s.set("nombre", p.nombre);
            s.set("dite", p.dite);
            s.set("ignoree", p.ignoree);
            s.set("version-dite", p.versionDite);
            if (!p.ecartee.isEmpty()) {
                s.set("ecartee", p.ecartee);
            }
            if (!p.revient.isEmpty()) {
                s.set("revient", p.revient);
                s.set("revient-de", p.revientDe);
            }
        }
        return y.saveToString();
    }

    /**
     * La mémoire relue. Une erreur pas encore signalée avant l'arrêt le sera après le démarrage.
     *
     * @throws InvalidConfigurationException si le texte n'est pas du YAML
     */
    static Pannes lire(String texte, ReglagesPannes reglages, long maintenant) throws InvalidConfigurationException {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(texte);
        Pannes pannes = new Pannes(reglages, maintenant);
        pannes.debut = y.getLong("debut", maintenant);
        pannes.appris = y.getBoolean("appris", pannes.appris);
        pannes.suivant = y.getInt("suivant", 1);
        pannes.dernierEnvoi = y.getLong("dernier-envoi", 0);
        ConfigurationSection toutes = y.getConfigurationSection("pannes");
        for (String numero : toutes == null ? Set.<String>of() : toutes.getKeys(false)) {
            ConfigurationSection s = toutes.getConfigurationSection(numero);
            if (s == null || !numero.matches("\\d{1,9}") || s.getString("cle") == null) {
                continue;
            }
            Panne p = new Panne(Integer.parseInt(numero), s.getString("cle"), s.getLong("premiere", maintenant));
            p.plugin = s.getString("plugin", "");
            p.version = s.getString("version", "");
            p.exception = s.getString("exception", "");
            p.ligne = s.getString("ligne", "");
            p.endroit = s.getString("endroit", "");
            p.pile = List.copyOf(s.getStringList("pile"));
            p.derniere = s.getLong("derniere", maintenant);
            p.nombre = s.getLong("nombre", 1);
            p.dite = s.getBoolean("dite", true);
            p.ignoree = s.getBoolean("ignoree", false);
            // un fichier écrit avant : la dernière version vue tient lieu de version dite
            p.versionDite = s.getString("version-dite", p.dite ? p.version : "");
            p.ecartee = s.getString("ecartee", "");
            p.revient = s.getString("revient", "");
            p.revientDe = s.getString("revient-de", "");
            pannes.connues.put(p.cle, p);
            pannes.suivant = Math.max(pannes.suivant, p.numero + 1);
            pannes.attendre(p);
        }
        return pannes;
    }
}
