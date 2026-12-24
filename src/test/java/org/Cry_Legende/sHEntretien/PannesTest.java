package org.Cry_Legende.sHEntretien;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** L'alerte panne sans serveur : ce qui fait une panne, quand elle est dite, ce que la mémoire garde. */
class PannesTest {

    private static final long SECONDE = 1000;
    private static final long MINUTE = 60 * SECONDE;
    private static final long HEURE = 60 * MINUTE;
    private static final long JOUR = 24 * HEURE;
    private static final long T0 = 1_800_000_000_000L;

    private static final LecteurPannes.Plugins PLUGINS = new LecteurPannes.Plugins(
            Map.of("SHGuide-2.5.0.jar", new LecteurPannes.Origine("SHGuide", "2.5.0"),
                    "SHMoney-1.0.jar", new LecteurPannes.Origine("SHMoney", "1.4.0")),
            Map.of("SHGuide", new LecteurPannes.Origine("SHGuide", "2.5.0"), "SHMoney", new LecteurPannes.Origine("SHMoney", "1.4.0")),
            "26.4");

    private static LecteurPannes.Lecture avecVersion(String version) {
        return new LecteurPannes.Lecture("cle", null, new LecteurPannes.Origine("SHGuide", version),
                erreur("SHGuide", "Erreur", null), null, List.of(), true);
    }

    private static Pannes.Avis dire(Pannes p, long quand) {
        Pannes.Avis avis = p.aDire(quand);
        if (avis != null) {
            p.dit(avis, true, quand);
        }
        return avis;
    }

    @Test
    @DisplayName("Une erreur déjà dite revient après une mise à jour : elle est redite, une seule fois, avec les autres revenues")
    void retourApresMiseAJour() throws Exception {
        Pannes p = pretes();
        p.noter(avecVersion("1.0"), T0);
        assertNotNull(dire(p, T0 + 2 * MINUTE));
        assertFalse(p.noter(avecVersion("1.0"), T0 + HEURE));
        assertTrue(p.noter(avecVersion("1.1"), T0 + JOUR));
        Pannes relue = Pannes.lire(p.ecrire(), reglages(0), T0 + JOUR);
        relue.demarre(T0 + JOUR);
        assertNull(relue.aDire(T0 + JOUR + 30 * MINUTE), "les revenues attendent une heure");
        Pannes.Avis avis = dire(relue, T0 + JOUR + 61 * MINUTE);
        assertNotNull(avis);
        assertEquals("version", avis.nouvelles().get(0).revient);
        assertEquals("1.0", avis.nouvelles().get(0).revientDe);
        assertFalse(relue.noter(avecVersion("1.1"), T0 + JOUR + 3 * HEURE));
        assertNull(relue.aDire(T0 + 2 * JOUR));
    }

    @Test
    @DisplayName("Sept jours pleins sans une erreur : son retour est redit ; une erreur de chaque semaine ne l'est pas")
    void retourApresSilence() {
        Pannes p = pretes();
        p.noter(avecVersion("1.0"), T0);
        dire(p, T0 + 2 * MINUTE);
        assertFalse(p.noter(avecVersion("1.0"), T0 + 7 * JOUR));
        assertTrue(p.noter(avecVersion("1.0"), T0 + 15 * JOUR));
        Pannes.Avis avis = dire(p, T0 + 15 * JOUR + 61 * MINUTE);
        assertEquals("silence", avis.nouvelles().get(0).revient);
        assertEquals("7", avis.nouvelles().get(0).revientDe);
    }

    @Test
    @DisplayName("Arrêt bloqué : le plugin nommé est celui qui se désactive, à sa ligne la plus haute")
    void arretBloque() throws Exception {
        Thread principal = new Thread("Server thread");
        StackTraceElement[] pile = {
                cadre(null, "java.lang.Thread", "sleep", 1),
                cadre("SHMoney-1.0.jar", "a.Base", "attendre", 12),
                cadre("SHGuide-2.5.0.jar", "b.Aide", "fermer", 30),
                cadre("SHGuide-2.5.0.jar", "b.SHGuide", "onDisable", 40),
                SERVEUR};
        GardeArret.Rapport r = GardeArret.examiner(Map.of(principal, pile), PLUGINS, 300);
        assertEquals("SHGuide 2.5.0", r.nom());
        assertEquals("Aide.fermer (Aide.java:30)", r.endroit());
        java.nio.file.Path f = java.nio.file.Files.createTempFile("arret", ".yml");
        java.nio.file.Files.writeString(f, GardeArret.ecrire(r));
        assertEquals(r.nom(), GardeArret.lire(f).nom());
        java.nio.file.Files.delete(f);
    }

    /** Un arrêt dont le serveur écrit {@code moParPas} Mo entre deux regards, puis plus rien. Rend la durée au moment de la coupure. */
    private static int coupure(int secondes, int max, int... moParPas) throws InterruptedException {
        long[] ecrits = {0};
        int[] pas = {-1};
        return GardeArret.attendre(secondes, max, () -> ecrits[0], s -> {
            if (pas[0] >= 0 && pas[0] < moParPas.length) {
                ecrits[0] += moParPas[pas[0]] * 1024L * 1024L;
            }
            pas[0]++;
        }, dite -> { });
    }

    @Test
    @DisplayName("Garde d'arrêt : un serveur bloqué est coupé à l'heure, une longue sauvegarde est attendue, jamais sans fin")
    void sauvegardeLongue() throws Exception {
        assertEquals(300, coupure(300, 1800), "bloqué : rien n'est écrit");
        assertEquals(300 + 4 * 130, coupure(300, 1800, 40, 40, 3, 2), "quatre pas de sauvegarde, puis un pas de silence");
        assertEquals(1800, coupure(300, 1800, java.util.stream.IntStream.generate(() -> 5).limit(100).toArray()), "au plus trente minutes");
        assertEquals(300, coupure(300, 0, 40, 40), "secondes-sauvegarde à 0 : la coupure ne regarde rien");
        assertEquals(300, GardeArret.attendre(300, 1800, () -> -1, s -> { }, dite -> { }), "système qui ne dit pas ce qui est écrit");
        assertEquals(10, coupure(10, 1800), "délai plus court que l'observation");
    }

    private final Set<String> joueurs = new HashSet<>();
    private final LecteurPannes lecteur = new LecteurPannes(joueurs::contains, journal -> journal.startsWith("SH"));

    private static YamlConfiguration jar(String nom) {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(PannesTest.class.getResourceAsStream("/" + nom), StandardCharsets.UTF_8));
    }

    private static ReglagesPannes reglages(int apprentissageHeures) {
        YamlConfiguration c = jar("config.yml");
        c.set("pannes.apprentissage-heures", apprentissageHeures);
        return ReglagesPannes.lire(c, motif -> {
            throw new AssertionError(motif);
        });
    }

    /** Une mémoire dont l'apprentissage est coupé, serveur démarré depuis longtemps. */
    private static Pannes pretes() {
        Pannes p = new Pannes(reglages(0), T0);
        p.demarre(T0 - HEURE);
        return p;
    }

    private static StackTraceElement cadre(String jar, String classe, String methode, int ligne) {
        return new StackTraceElement(jar, null, null, classe, methode, classe.substring(classe.lastIndexOf('.') + 1) + ".java", ligne);
    }

    private static <T extends Throwable> T pile(T erreur, StackTraceElement... cadres) {
        erreur.setStackTrace(cadres);
        return erreur;
    }

    private static final StackTraceElement SERVEUR = cadre(null, "net.minecraft.server.MinecraftServer", "tickServer", 1500);

    private static LigneConsole erreur(String journal, String message, Throwable t) {
        return new LigneConsole("Server thread", "ERROR", journal, message, t);
    }

    private LecteurPannes.Lecture lire(String journal, String message, Throwable t) {
        return lecteur.lire(erreur(journal, message, t), PLUGINS);
    }

    private String cle(String journal, String message) {
        return lire(journal, message, null).cle();
    }

    private static NullPointerException npe(int ligne) {
        return pile(new NullPointerException("Cannot invoke \"x.y()\" because \"z\" is null"),
                cadre("SHGuide-2.5.0.jar", "org.Cry_Legende.sHGuide.GuideMenu", "ouvrir", ligne),
                cadre("SHGuide-2.5.0.jar", "org.Cry_Legende.sHGuide.SHGuide", "lambda$onEnable$" + ligne, 80), SERVEUR);
    }

    private static String message(Pannes.Avis avis) {
        YamlConfiguration textes = jar("messages.yml");
        return AvisDiscord.ecrire(avis, reglages(0), "Opale", (cle, variables) -> {
            String t = textes.getString(cle, "");
            for (Map.Entry<String, String> v : variables.entrySet()) {
                t = t.replace("{" + v.getKey() + "}", v.getValue());
            }
            return t;
        });
    }

    // ------------------------------------------------------------------ une seule fois

    @Test
    @DisplayName("la même erreur 1 000 fois donne un seul message, qui dit combien de fois")
    void milleFoisLaMeme() {
        Pannes p = pretes();
        for (int i = 0; i < 1000; i++) {
            p.noter(lire("Minecraft", "Could not pass event PlayerJoinEvent to SHGuide v2.5.0", npe(142)), T0 + i);
        }
        assertNull(p.aDire(T0 + 59 * SECONDE), "les erreurs du même moment sont attendues 60 s");
        Pannes.Avis avis = p.aDire(T0 + 60 * SECONDE);
        assertEquals(1, avis.nouvelles().size());
        String envoye = message(avis);
        assertTrue(envoye.contains("Nouvelle erreur sur Opale"), envoye);
        assertTrue(envoye.contains("**SHGuide 2.5.0** · 1 000 fois"), envoye);
        assertTrue(envoye.contains("NullPointerException: Cannot invoke"), envoye);
        assertTrue(envoye.contains("GuideMenu.ouvrir (GuideMenu.java:142)"), envoye);
        p.dit(avis, true, T0 + 60 * SECONDE);

        p.noter(lire("Minecraft", "Could not pass event PlayerJoinEvent to SHGuide v2.5.0", npe(142)), T0 + JOUR);
        assertNull(p.aDire(T0 + 2 * JOUR), "déjà dite");
        assertEquals(1001, p.dernieres(10).getFirst().nombre);
    }

    @Test
    @DisplayName("deux erreurs différentes sont dites ensemble, et une troisième attend dix minutes")
    void deuxErreurs() {
        Pannes p = pretes();
        p.noter(lire("Minecraft", "Could not pass event PlayerJoinEvent to SHGuide v2.5.0", npe(142)), T0);
        p.noter(lire("SHMoney", "Base de données injoignable", null), T0 + 30 * SECONDE);
        Pannes.Avis avis = p.aDire(T0 + 61 * SECONDE);
        assertEquals(List.of("SHGuide", "SHMoney"), avis.nouvelles().stream().map(x -> x.plugin).toList());
        assertTrue(message(avis).contains("2 nouvelles erreurs sur Opale"));
        p.dit(avis, true, T0 + 61 * SECONDE);

        p.noter(lire("SHMoney", "Autre chose", null), T0 + 2 * MINUTE);
        assertNull(p.aDire(T0 + 5 * MINUTE));
        assertNotNull(p.aDire(T0 + 61 * SECONDE + 10 * MINUTE));
    }

    @Test
    @DisplayName("une rafale de 100 erreurs : un message, 8 décrites et 92 comptées")
    void rafale() {
        Pannes p = pretes();
        for (int i = 0; i < 100; i++) {
            // 100 messages qui diffèrent par une lettre, pas par un nombre
            p.noter(lire("SHMoney", "Panne " + (char) ('a' + i / 26) + (char) ('a' + i % 26) + " au démarrage " + "x".repeat(300), null), T0 + i);
        }
        Pannes.Avis avis = p.aDire(T0 + 2 * MINUTE);
        assertEquals(100, avis.nouvelles().size());
        String envoye = message(avis);
        assertEquals(8, envoye.split("\\*\\*SHMoney 1\\.4\\.0\\*\\*", -1).length - 1, envoye);
        assertTrue(envoye.contains("et 92 autres"), envoye);
        assertTrue(envoye.length() < 4096, "Discord refuse un encart de plus de 4 096 caractères : " + envoye.length());
        p.dit(avis, true, T0 + 2 * MINUTE);
        assertNull(p.aDire(T0 + JOUR), "les 92 autres ne reviennent pas");
    }

    // ------------------------------------------------------------------ ce qui reconnaît une panne

    @Test
    @DisplayName("nombres, coordonnées, UUID, adresses et pseudos ne changent pas une panne")
    void variantes() {
        joueurs.addAll(Set.of("LuxYiioss", "Rapam"));
        assertEquals(cle("SHMoney", "Solde de LuxYiioss illisible (1 250,50)"), cle("SHMoney", "Solde de Rapam illisible (7)"));
        assertEquals(cle("SHMoney", "Coffre en world, -12.5, 64, 300 vide"), cle("SHMoney", "Coffre en world, 8, 70.25, -9 vide"));
        assertEquals(cle("SHMoney", "Île 6f1ed002-ab51-3c41-9f2a-0d7c8a4b1e55 absente"), cle("SHMoney", "Île 00000000-0000-4000-8000-0000000000af absente"));
        assertEquals(cle("Minecraft", "Paquet Move@1a2b3c refusé pour /82.64.10.2:51234"), cle("Minecraft", "Paquet Move@ff09e1 refusé pour /[2a01:e0a::12]:4000"));
        assertNotEquals(cle("SHMoney", "Solde illisible"), cle("SHMoney", "Solde négatif"));
        assertNotEquals(cle("SHMoney", "Solde illisible"), cle("SHGuide", "Solde illisible"), "deux plugins, deux pannes");
    }

    @Test
    @DisplayName("un joueur qui porte le nom d'un mot courant ne rend pas nouvelle une panne connue")
    void pseudoCommeUnMot() {
        Pannes p = pretes();
        assertTrue(p.noter(lire("SHMoney", "Erreur de lecture du fichier 1", null), T0));
        joueurs.add("lecture");
        assertFalse(p.noter(lire("SHMoney", "Erreur de lecture du fichier 2", null), T0));
    }

    @Test
    @DisplayName("avec une exception : le plugin, l'exception d'origine et l'endroit, jamais le numéro de ligne ni le message")
    void exceptions() {
        LecteurPannes.Lecture premiere = lire("Minecraft", "Could not pass event A to SHGuide v2.4.1", npe(142));
        assertEquals(premiere.cle(), lire("Minecraft", "Could not pass event B to SHGuide v2.5.0", npe(151)).cle());
        assertEquals("SHGuide", premiere.origine().plugin());

        // enveloppée par le serveur : l'exception d'origine compte
        Throwable enveloppe = pile(new RuntimeException("Unhandled exception executing command", npe(142)), SERVEUR);
        LecteurPannes.Lecture commande = lire("Minecraft", "Command exception: /guide", enveloppe);
        assertEquals(premiere.cle(), commande.cle());
        assertTrue(commande.texte().endsWith("NullPointerException: Cannot invoke \"x.y()\" because \"z\" is null"), commande.texte());

        IllegalStateException autre = pile(new IllegalStateException("x"), npe(142).getStackTrace());
        assertNotEquals(premiere.cle(), lire("Minecraft", "Could not pass event A to SHGuide v2.4.1", autre).cle());
    }

    @Test
    @DisplayName("sans plugin dans la pile, le message départage : deux plugins qui ne se chargent pas sont deux pannes")
    void exceptionsDuServeur() {
        String a = lire("Minecraft", "Could not load 'plugins/A.jar'", pile(new IllegalArgumentException(), SERVEUR)).cle();
        assertNotEquals(a, lire("Minecraft", "Could not load 'plugins/B.jar'", pile(new IllegalArgumentException(), SERVEUR)).cle());
        assertEquals(a, lire("Minecraft", "Could not load 'plugins/A.jar'", pile(new IllegalArgumentException(), SERVEUR)).cle());
        LecteurPannes.Lecture sansPile = lire("SHMoney", "Erreur", pile(new NullPointerException()));
        assertEquals("SHMoney", sansPile.origine().plugin());
        assertEquals("", sansPile.endroit());
    }

    @Test
    @DisplayName("un plugin arrêté pendant son chargement se reconnaît à son fichier")
    void pluginPasCharge() {
        LecteurPannes.Lecture l = lire("Minecraft", "Could not load 'plugins/SHTruc-1.3.jar'",
                pile(new IllegalStateException("x"), cadre("SHTruc-1.3.jar", "org.x.Truc", "<init>", 5), SERVEUR));
        assertEquals(new LecteurPannes.Origine("SHTruc", "1.3"), l.origine());
    }

    @Test
    @DisplayName("une ligne écrite en couleur est lue sans ses codes, et reste lisible après un redémarrage")
    void ligneEnCouleur() throws Exception {
        String texte = "Version du serveur non gérée 🎄";
        LigneConsole couleur = erreur("SHGuide", "\u001B[0;91m" + texte + "\u001B[0m\u0007", null);
        assertEquals(texte, couleur.lisible().message());
        assertEquals("[Server thread/ERROR]: [SHGuide] " + texte, couleur.lisible().brute());
        // avec ses codes, le YAML rangerait la ligne en données binaires : au démarrage suivant, elle se lirait « [B@611ef2d6 »
        YamlConfiguration brute = new YamlConfiguration();
        brute.set("ligne", couleur.message());
        YamlConfiguration relue = new YamlConfiguration();
        relue.loadFromString(brute.saveToString());
        assertTrue(relue.getString("ligne").startsWith("[B@"), brute.saveToString());
        LigneConsole simple = erreur("SHGuide", texte, null);
        assertSame(simple, simple.lisible());
        assertEquals(lecteur.lire(simple, PLUGINS).cle(), lecteur.lire(couleur, PLUGINS).cle());

        Pannes p = pretes();
        p.noter(lecteur.lire(couleur, PLUGINS), T0);
        String ecrit = p.ecrire();
        assertFalse(ecrit.contains("!!binary"), ecrit);
        assertEquals(texte, Pannes.lire(ecrit, reglages(0), T0).dernieres(1).getFirst().ligne);
        assertEquals("a&b < > § 5", Masque.lisible("a&b < > § 5"));
        assertEquals("rouge", Masque.lisible("§crou§lge\uD83C"));
    }

    @Test
    @DisplayName("un trait et une pile écrite ligne par ligne ne sont pas des pannes")
    void lignesMuettes() {
        assertNull(lire("Minecraft", "------------------------------", null));
        assertNull(lire("Minecraft", "", null));
        assertNull(lire("Minecraft", "\tat SHGuide-2.5.0.jar//org.x.Y.z(Y.java:1)", null));
        assertNull(lire("Minecraft", "    at java.base/java.lang.Thread.run(Thread.java:1)", null));
        assertNotNull(lire("SHMoney", "  plugins installés mais non activés : X", null));
    }

    // ------------------------------------------------------------------ apprentissage, oubli, démarrage

    @Test
    @DisplayName("la première journée est apprise en silence, un seul message en donne le nombre")
    void apprentissage() {
        Pannes p = new Pannes(reglages(24), T0);
        p.demarre(T0);
        p.noter(lire("SHMoney", "Une", null), T0);
        p.noter(lire("SHMoney", "Deux", null), T0 + 23 * HEURE);
        assertNull(p.aDire(T0 + 23 * HEURE + 30 * MINUTE));
        assertTrue(p.finApprentissage(T0 + HEURE) == T0 + JOUR);
        Pannes.Avis avis = p.aDire(T0 + JOUR);
        assertEquals(2, avis.apprises());
        assertTrue(message(avis).contains("Apprentissage fini, 2 erreurs déjà connues"), message(avis));
        p.dit(avis, true, T0 + JOUR);
        assertNull(p.aDire(T0 + 3 * JOUR), "dit une seule fois");
        assertFalse(p.noter(lire("SHMoney", "Une", null), T0 + 3 * JOUR));
        assertTrue(p.noter(lire("SHMoney", "Trois", null), T0 + 3 * JOUR));
        assertEquals(1, p.aDire(T0 + 3 * JOUR + 2 * MINUTE).nouvelles().size());
    }

    @Test
    @DisplayName("muette depuis 30 jours, une panne est oubliée et redevient nouvelle ; ignorée, elle le reste")
    void oubli() {
        Pannes p = pretes();
        p.noter(lire("SHMoney", "Une", null), T0);
        p.noter(lire("SHMoney", "Deux", null), T0);
        p.dit(p.aDire(T0 + 2 * MINUTE), true, T0 + 2 * MINUTE);
        assertTrue(p.ignorer(2).ignoree);
        p.oublier(T0 + 30 * JOUR);
        assertEquals(2, p.nombre());
        assertTrue(p.noter(lire("SHMoney", "Une", null), T0 + 31 * JOUR), "oubliée au bout de 30 jours, même sans ménage");
        p.oublier(T0 + 62 * JOUR);
        assertEquals(1, p.nombre());
        assertFalse(p.noter(lire("SHMoney", "Deux", null), T0 + 62 * JOUR));
        assertNull(p.aDire(T0 + 63 * JOUR));
        assertFalse(p.ignorer(2).ignoree, "la même commande la surveille de nouveau");
        assertNull(p.aDire(T0 + 64 * JOUR), "et elle reste connue");
        assertNull(p.ignorer(99));
    }

    @Test
    @DisplayName("les erreurs du démarrage attendent deux minutes après lui")
    void demarrage() {
        Pannes p = new Pannes(reglages(0), T0);
        p.noter(lire("SHMoney", "Au chargement", null), T0);
        assertNull(p.aDire(T0 + HEURE), "tant que le serveur ne tourne pas, rien ne part");
        p.demarre(T0 + 30 * SECONDE);
        assertNull(p.aDire(T0 + 149 * SECONDE));
        assertNotNull(p.aDire(T0 + 150 * SECONDE));
    }

    @Test
    @DisplayName("après un redémarrage : une panne connue le reste, une panne pas encore dite l'est")
    void redemarrage() throws Exception {
        Pannes avant = pretes();
        avant.noter(lire("Minecraft", "Could not pass event A to SHGuide v2.5.0", npe(142)), T0);
        avant.dit(avant.aDire(T0 + 2 * MINUTE), true, T0 + 2 * MINUTE);
        avant.noter(lire("SHMoney", "Arrêt en cours, « & » et \uD83D\uDD25 : pas écrit", null), T0 + 3 * MINUTE);
        avant.noter(lire("SHMoney", "Bruit", null), T0 + 3 * MINUTE);
        avant.ignorer(3);

        Pannes apres = Pannes.lire(avant.ecrire(), reglages(0), T0 + HEURE);
        apres.demarre(T0 + HEURE);
        assertFalse(apres.noter(lire("Minecraft", "Could not pass event A to SHGuide v2.5.0", npe(142)), T0 + HEURE));
        assertFalse(apres.noter(lire("SHMoney", "Bruit", null), T0 + HEURE));
        assertNull(apres.aDire(T0 + HEURE + MINUTE));
        Pannes.Avis avis = apres.aDire(T0 + HEURE + 2 * MINUTE);
        assertEquals(List.of("Arrêt en cours, « & » et \uD83D\uDD25 : pas écrit"), avis.nouvelles().stream().map(x -> x.ligne).toList());
        Panne guide = apres.numero(1);
        assertEquals(2, guide.nombre);
        assertEquals(T0, guide.premiere);
        assertEquals("NullPointerException", guide.exception);
        assertEquals(2, guide.pile.size());
        assertTrue(apres.noter(lire("SHMoney", "Nouvelle", null), T0 + HEURE));
        assertEquals("Nouvelle", apres.numero(4).ligne, "les numéros continuent");
    }

    @Test
    @DisplayName("un envoi raté ne perd rien")
    void envoiRate() {
        Pannes p = pretes();
        p.noter(lire("SHMoney", "Une", null), T0);
        assertNotNull(p.aDire(T0 + MINUTE));
        p.reporter(T0 + 3 * MINUTE);
        assertNull(p.aDire(T0 + 2 * MINUTE));
        assertEquals(1, p.aDire(T0 + 3 * MINUTE).nouvelles().size());
    }

    @Test
    @DisplayName("mémoire pleine : les plus anciennes déjà dites partent d'abord")
    void memoirePleine() {
        YamlConfiguration c = jar("config.yml");
        c.set("pannes.apprentissage-heures", 0);
        c.set("pannes.memoire-max", 10);
        Pannes p = new Pannes(ReglagesPannes.lire(c, m -> { }), T0);
        p.demarre(T0 - HEURE);
        for (char x = 'a'; x < 'k'; x++) {
            p.noter(lire("SHMoney", "Panne " + x + x, null), T0 + x);
        }
        p.dit(p.aDire(T0 + 2 * MINUTE), true, T0 + 2 * MINUTE);
        p.noter(lire("SHMoney", "Encore une", null), T0 + 3 * MINUTE);
        assertEquals(10, p.nombre());
        assertNull(p.numero(1));
        assertNotNull(p.numero(11));
    }

    // ------------------------------------------------------------------ bruits connus

    @Test
    @DisplayName("les bruits du jeu livrés dans la config sont ignorés, pas les vraies pannes qui leur ressemblent")
    void bruits() {
        ReglagesPannes r = reglages(0);
        List<LigneConsole> bruits = new ArrayList<>(List.of(
                new LigneConsole("Server thread", "WARN", "net.minecraft.server.network.ServerGamePacketListenerImpl", "Rapam moved too quickly! 12.0,3.0,4.0", null),
                new LigneConsole("Server thread", "WARN", "", "Rapam moved wrongly!", null),
                new LigneConsole("Netty Epoll Server IO #3", "WARN", "io.netty.channel.DefaultChannelPipeline", "An exceptionCaught() event was fired",
                        new java.io.IOException("Connection reset by peer")),
                new LigneConsole("Netty Epoll Server IO #1", "ERROR", "ViaVersion", "Paquet refusé", new IllegalStateException("Badly compressed packet - size of 3 is below server threshold of 256")),
                new LigneConsole("Server thread", "WARN", "", "Can't keep up! Is the server overloaded? Running 2034ms or 40 ticks behind", null),
                new LigneConsole("Watchdog Thread", "ERROR", "Minecraft", "Current Thread: Server thread", null),
                new LigneConsole("Watchdog Thread", "ERROR", "Minecraft", "Entire Thread Dump:", null),
                new LigneConsole("Yggdrasil Key Fetcher", "ERROR", "com.mojang.authlib.yggdrasil.ServicesKeyInfo", "Failed to request yggdrasil public key", null),
                new LigneConsole("Server thread", "WARN", "PlaceholderAPI", "Failed to download expansion information",
                        new java.io.IOException("Server returned HTTP response code: 524 for URL: https://ecloud.placeholderapi.com/api/v3/?platform=bukkit")),
                new LigneConsole("Stats", "ERROR", "SuperiorSkyblock2", "java.lang.RuntimeException: Received error code when submitting stats: 502", null)));
        for (LigneConsole l : bruits) {
            assertTrue(r.ignore(l), l.brute());
        }
        for (LigneConsole l : List.of(
                new LigneConsole("Watchdog Thread", "ERROR", "Minecraft", "The server has not responded for 12 seconds! Creating thread dump", null),
                erreur("SHMoney", "Base injoignable", new java.io.IOException("Connection reset by peer")),
                erreur("SHMoney", "Lost connection to MySQL server during query", null),
                erreur("SHMoney", "Délai dépassé", new java.net.SocketTimeoutException("Read timed out")))) {
            assertFalse(r.ignore(l), l.brute());
        }
    }

    @Test
    @DisplayName("un motif illisible est laissé de côté et nommé")
    void motifIllisible() {
        YamlConfiguration c = jar("config.yml");
        c.set("pannes.ignores", List.of("(", "bruit"));
        List<String> avertis = new ArrayList<>();
        assertEquals(1, ReglagesPannes.lire(c, avertis::add).ignores().size());
        assertEquals(1, avertis.size());
        assertTrue(avertis.getFirst().contains("« ( »"), avertis.getFirst());
    }
}
