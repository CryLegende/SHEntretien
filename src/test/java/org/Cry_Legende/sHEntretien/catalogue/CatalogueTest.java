package org.Cry_Legende.sHEntretien.catalogue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogueTest {

    private static final Catalogue.Public JOUEURS = new Catalogue.Public(List.of(), true);

    @TempDir
    Path plugins;
    private Catalogue c;

    @BeforeEach
    void preparer() throws IOException {
        c = catalogue(new Dossier("opale", plugins));
        jar("SHHomes", "Des maisons sur l'île", Map.of("config.yml", "limite: 3\n"));
        ecrire("SHHomes/config.yml", """
                # Homes sur l'île du joueur. Rechargement : /shhomes reload
                # Nombre de homes par joueur
                limite: 5
                mysql:
                  hote: localhost
                  password: "Zx81-tres-secret"
                """);
        c.rafraichir();
    }

    private Catalogue catalogue(Dossier... dossiers) {
        Tri tri = new Tri(List.of("data*", "logs"), List.of("**/wins.yml"), List.of("**/exemples/**"), List.of("secret", "chance", "poids"), 512 * 1024);
        Catalogue k = new Catalogue(new Mots(Map.of("spawner", "spawneur")), tri, List.of(dossiers), 0);
        k.nomsDuJeu("assets/noms.yml");
        return k;
    }

    private void jar(String nom, String description, Map<String, String> fichiers) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(plugins.resolve(nom + "-1.0.jar")))) {
            z.putNextEntry(new ZipEntry("plugin.yml"));
            z.write(("name: " + nom + "\nversion: 1.0\ndescription: \"" + description + "\"\ncommands:\n  " + nom.toLowerCase() + ":\n    description: Commande de " + nom + "\n    usage: /<command> <liste|reload>\n")
                    .getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, String> e : fichiers.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private void ecrire(String relatif, String texte) throws IOException {
        Path p = plugins.resolve(relatif);
        Files.createDirectories(p.getParent());
        Files.writeString(p, texte);
    }

    private String chercher(String mots) {
        return c.chercher(new Catalogue.Demande(List.of(mots), 10, Set.of(), "", Catalogue.Public.EQUIPE));
    }

    private String pourJoueur(String mots) {
        return c.chercher(new Catalogue.Demande(List.of(mots), 10, Set.of(), "", JOUEURS));
    }

    private String lire(String reference) {
        return c.lire(reference, Catalogue.Public.EQUIPE, 6000);
    }

    @Test
    void unPluginAjoutePuisRetireNeDemandeRien() throws IOException {
        assertFalse(chercher("vitesse du ballon").contains("SHBallon/"));
        // il arrive : son jar, puis les réglages qu'il écrit
        jar("SHBallon", "Un ballon à pousser", Map.of("config.yml", "vitesse: 2\n"));
        ecrire("SHBallon/config.yml", "# Vitesse du ballon, en blocs par seconde\nvitesse: 4\n");
        assertTrue(c.rafraichir() > 0);
        assertTrue(chercher("vitesse du ballon").startsWith("SHBallon/config.yml#vitesse = 4 — Vitesse du ballon"));
        assertTrue(chercher("shballon vitesse").contains("SHBallon/config.yml#vitesse"));
        assertTrue(lire("SHBallon/config.yml#vitesse").contains("Changé par l'équipe : vitesse (à l'origine 2)"));
        assertTrue(lire("SHBallon/config.yml#vitesse").endsWith("Pour l'appliquer : /shballon reload (dans la console, sans « / »)."));
        assertTrue(lire("SHBallon").startsWith("SHBallon 1.0 : Un ballon à pousser"));
        assertTrue(lire("commande:/shballon").contains("Commande de SHBallon"));
        assertEquals(List.of("SHBallon", "SHHomes"), c.plugins());
        // il part : le jar seulement, ses réglages restent derrière lui
        Files.delete(plugins.resolve("SHBallon-1.0.jar"));
        c.rafraichir();
        assertFalse(chercher("vitesse du ballon").contains("SHBallon"));
        assertTrue(lire("SHBallon/config.yml#vitesse").startsWith("Introuvable"));
        assertTrue(lire("commande:/shballon").startsWith("Aucune commande"));
        assertEquals(List.of("SHHomes"), c.plugins());
    }

    @Test
    void unFichierChangeSeVoitAuRegardSuivant() throws IOException {
        assertTrue(chercher("nombre de homes").startsWith("SHHomes/config.yml#limite = 5"));
        ecrire("SHHomes/config.yml", "# Nombre de homes par joueur\nlimite: 8\ncouleur: turquoise\n");
        assertEquals(1, c.rafraichir());
        assertTrue(chercher("turquoise").startsWith("SHHomes/config.yml#couleur = turquoise"));
        assertEquals(0, c.rafraichir());
        // réécrit à l'identique : rien à refaire
        Files.setLastModifiedTime(plugins.resolve("SHHomes/config.yml"), FileTime.fromMillis(System.currentTimeMillis() + 5_000));
        assertEquals(0, c.rafraichir());
    }

    @Test
    void unFichierQuiChangeSansArretEstLaisseAuRepos() throws IOException {
        ecrire("SHHomes/passages.yml", "passages: 1\n");
        assertEquals(1, c.rafraichir());
        for (int i = 2; i <= 4; i++) {
            ecrire("SHHomes/passages.yml", "passages: " + "1".repeat(i) + "\n");
            assertEquals(1, c.rafraichir());
        }
        ecrire("SHHomes/passages.yml", "passages: 123456789\n");
        assertEquals(0, c.rafraichir());
        // ce qui se lit reste du moment
        assertTrue(chercher("passages").contains("SHHomes/passages.yml#passages = 123456789"));
    }

    @Test
    void aucunMotDePasseNeSort() {
        for (String t : List.of(chercher("mysql password"), lire("SHHomes/config.yml"), lire("SHHomes/config.yml#mysql"), lire("SHHomes/config.yml#mysql.password"))) {
            assertFalse(t.contains("Zx81"), t);
        }
        assertTrue(lire("SHHomes/config.yml#mysql").contains("password: " + SansSecret.MASQUE));
        assertTrue(SansSecret.secret("discord.webhook", "https://discord.com/api/webhooks/1/abc"));
        assertTrue(SansSecret.secret("api.key", "a8Fk29dLqP03"));
        assertFalse(SansSecret.secret("recompense.cle", "Rare"));
        assertFalse(SansSecret.secret("gains.tokens", "10"));
        assertEquals("proxy «adresse» ici", SansSecret.texte("proxy 51.83.12.9 ici"));
        assertEquals("sur 127.0.0.1", SansSecret.texte("sur 127.0.0.1"));
    }

    @Test
    void rienDeCachePourUnJoueurMemeDansUnPluginInconnu() throws IOException {
        jar("SHTresor", "Coffres au trésor", Map.of());
        ecrire("SHTresor/lots.yml", """
                lots:
                  perle:
                    nom: Perle du coffre
                    chance: 12.5
                    quantite: 3
                  secret-final:
                    nom: Couronne du coffre
                """);
        ecrire("SHTresor/quetes/secretes.yml", "nom: Le coffre oublié\n");
        c.rafraichir();
        assertTrue(lire("SHTresor/lots.yml#lots").contains("chance: 12.5"));
        String t = pourJoueur("coffre perle couronne oublié") + c.lire("SHTresor/lots.yml#lots", JOUEURS, 6000) + c.lire("SHTresor/quetes/secretes.yml", JOUEURS, 6000)
                + c.lire("SHTresor", JOUEURS, 6000) + c.lire("SHTresor/lots.yml#lots.perle.chance", JOUEURS, 6000);
        assertTrue(t.contains("Perle du coffre") && t.contains("quantite: 3"), t);
        ecrire("SHTresor/zones.yml", """
                zones:
                  grotte:
                    nom: La grotte
                    lots:
                      # Trésor sous le pont
                      secret-final:
                        nom: Diadème
                tirage:
                  # Clés 26 %, jackpots 1 %
                  - type: os
                    chance: 5
                    secret: La relique, sous le pont
                  - {type: miel, poids: 40, texte: "à voir"}
                """);
        ecrire("SHTresor/messages.yml", "porte: Ouverte\n");
        c.documentation(new Documentation(List.of(new Documentation.Page("shtresor", "SHTresor", "Des trésors.", "## Chances\n\nLa perle tombe une fois sur huit, le diadème jamais.\n", true))));
        c.commandes(List.of(new Catalogue.Commande("tresor", List.of(), "Ouvre le trésor", "", "SHTresor", true), new Catalogue.Commande("tresoradmin", List.of(), "Donne un trésor", "shtresor.admin", "SHTresor", null)));
        c.rafraichir();
        t += pourJoueur("trésor grotte tirage perle diadème pont relique miel chances") + c.lire("doc:shtresor#Chances", JOUEURS, 6000) + c.lire("commande:/tresoradmin", JOUEURS, 6000)
                + c.lire("SHTresor", JOUEURS, 6000);
        for (String r : List.of("zones.yml", "zones.yml#zones", "zones.yml#zones.grotte", "zones.yml#zones.grotte.lots", "zones.yml#tirage")) {
            t += c.lire("SHTresor/" + r, JOUEURS, 6000) + c.lire("SHTresor/" + r, JOUEURS, 40);
        }
        assertTrue(t.contains("La grotte") && t.contains("type: miel") && t.contains("/tresor : Ouvre le trésor"), t);
        for (String non : List.of("Diadème", "sous le pont", "relique", "26 %", "40", "une fois sur huit", "tresoradmin")) {
            assertFalse(t.contains(non), non + " dans " + t);
        }
        assertEquals("Ceci ne se dit pas aux joueurs.", c.lire("SHTresor", new Catalogue.Public(List.of("SHTresor/**"), true), 6000));
        for (String non : List.of("12.5", "Couronne", "oublié", "secretes.yml")) {
            assertFalse(t.contains(non), non + " dans " + t);
        }
    }

    @Test
    void unSecretSeCacheOuQuIlSoitEcrit() throws IOException {
        ecrire("SHHomes/acces.yml", """
                # Ancien accès, password: Zx81Tres9secret
                # gardé pour mémoire
                mysql: {host: localhost, password: Abc123Def456, token: Xyz98abc, base: Opale}
                api-keys:
                  - msk_a8Fk29dLqP03
                  - msk_b9Gl30eMrQ14 # la seconde
                cles:
                  mineskin: abcdefghijklmnopqrstuvwxyzab
                redis: redis://:motdepasse9@cache:6379
                comptes:
                  - nom: site
                    password: "Qw12er34"
                  - {nom: bot, secret: Ty56ui78, role: lecture}
                bloc:
                  password: |
                    Ligne1secrete
                    Ligne2secrete
                  suite: visible # Yu90io
                """);
        ecrire("SHHomes/acces.json", "{\"hote\": \"a\", \"password\": \"Json12Secret\", \"token\": \"Json34Jeton\", \"port\": 5}\n");
        c.rafraichir();
        StringBuilder t = new StringBuilder(chercher("accès password token mysql api keys cles mineskin redis comptes site bot bloc"));
        for (String r : List.of("acces.yml", "acces.yml#mysql", "acces.yml#mysql.password", "acces.yml#api-keys", "acces.yml#cles", "acces.yml#redis", "acces.yml#comptes", "acces.yml#bloc", "acces.json",
                "acces.json#password", "acces.json#port")) {
            t.append(lire("SHHomes/" + r)).append('\n').append(c.lire("SHHomes/" + r, Catalogue.Public.EQUIPE, 60)).append('\n');
        }
        for (String secret : List.of("Zx81", "Abc123", "Xyz98", "msk_", "abcdefghij", "motdepasse9", "Qw12", "Ty56", "Ligne1", "Ligne2", "Json12", "Json34")) {
            assertFalse(t.toString().contains(secret), secret + " dans " + t);
        }
        // et rien d'autre ne disparaît
        assertTrue(lire("SHHomes/acces.yml#mysql").contains("mysql: {host: localhost, password: «masqué», token: «masqué», base: Opale}"), lire("SHHomes/acces.yml#mysql"));
        assertTrue(lire("SHHomes/acces.yml#comptes").contains("- {nom: bot, secret: «masqué», role: lecture}"), lire("SHHomes/acces.yml#comptes"));
        assertTrue(lire("SHHomes/acces.yml#bloc").contains("  suite: visible"), lire("SHHomes/acces.yml#bloc"));
        for (String ip : List.of("http://51.83.12.9/api", "l'adresse est 51.83.12.9.", "depuis 2a01:4f8:221:1::2 hier", "188.40.89.176")) {
            assertTrue(SansSecret.texte(ip).contains("«adresse»"), ip + " → " + SansSecret.texte(ip));
        }
        for (String non : List.of("10.0.0.1", "plage 51.83.0.0/16", "version 26.4.1.2 non", "de 12:30:45 à 13:00:00", "minecraft:stone", "127.0.0.1:3306")) {
            assertEquals(non.startsWith("version") ? SansSecret.texte(non) : non, SansSecret.texte(non));
        }
    }

    @Test
    void uneLongueListeSeCompareSeLitEtSeCherche() throws IOException {
        StringBuilder jar = new StringBuilder("lots:\n");
        for (int i = 1; i <= 80; i++) {
            jar.append("  - nom: objet numero ").append(i).append("\n    prix: 150\n");
        }
        jar("SHVente", "Des ventes", Map.of("lots.yml", jar.toString()));
        ecrire("SHVente/lots.yml", jar.toString().replace("objet numero 71\n    prix: 150", "couronne\n    prix: 9999"));
        c.rafraichir();
        assertTrue(lire("SHVente/lots.yml#lots").contains("Changé par l'équipe : lots"));
        assertTrue(chercher("couronne").contains("SHVente/lots.yml#lots"), chercher("couronne"));
        String court = c.lire("SHVente/lots.yml#lots", Catalogue.Public.EQUIPE, 300);
        assertTrue(court.contains("objet numero 1\n") && court.contains("(coupé : 161 lignes en tout)"), court);
    }

    @Test
    void unFichierBizarreNArretePasLesAutres() throws IOException {
        ecrire("SHHomes/bizarre.yml", "\"\": 5\n? [a, b]\n: liste\nok: 1\n");
        ecrire("SHHomes/retours.yml", "un: 1\rdeux: 2\r# fin\rtrois: 3\u0085\n");
        ecrire("SHHomes/accolade.yml", "texte: 'x {a: \"" + "\\\\n".repeat(6_000) + "\"} y'\nvide: ''\n");
        ecrire("SHHomes/suite.yml", "nenuphar: 3\n");
        // un emoji sur chaque fin de bloc de 1 024 caractères possible
        for (int i = 1_016; i < 1_026; i++) {
            ecrire("SHHomes/emoji" + i + ".yml", "texte: '" + "a".repeat(i) + "\uD83C\uDFEE lampion'\nfin" + i + ": oui\n");
        }
        ecrire("SHHomes/image.yml", "image: " + "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0".repeat(12) + "\nnom: tournesol\n");
        c.rafraichir();
        assertTrue(chercher("nenuphar").contains("SHHomes/suite.yml#nenuphar = 3"));
        assertEquals(Map.of(), c.resume().illisibles());
        assertTrue(chercher("fin1020").contains("SHHomes/emoji1020.yml#fin1020 = oui"));
        assertTrue(chercher("tournesol").contains("SHHomes/image.yml#nom = tournesol"));
        assertTrue(lire("SHHomes/retours.yml#deux").contains("deux: 2"));
        for (String r : List.of("SHHomes/bizarre.yml", "SHHomes/retours.yml", "SHHomes/accolade.yml", "SHHomes/accolade.yml#texte")) {
            assertFalse(lire(r).isBlank());
            assertFalse(c.lire(r, JOUEURS, 500).isBlank());
        }
    }

    @Test
    void unExtraitSArreteALaCleSuivante() throws IOException {
        ecrire("SHHomes/articles.yml", """
                articles:
                  # Prix du seau
                  water_bucket:
                    achat: 2000
                    lore:
                      - "Un seau"
                      - "plein"

                  # Prix du seau vide
                  bucket:
                    achat: 500
                """);
        c.rafraichir();
        String t = lire("SHHomes/articles.yml#articles.water_bucket");
        assertTrue(t.contains("# Prix du seau\nwater_bucket:\n  achat: 2000\n  lore:\n    - \"Un seau\"\n    - \"plein\"\nPour l'appliquer : /shhomes reload"), t);
        assertTrue(lire("SHHomes/articles.yml#articles.bucket.inconnu").contains("la section la plus proche"));
    }

    @Test
    void leNomFrancaisDuJeuMeneAuReglage() throws IOException {
        ecrire("SHHomes/assets/noms.yml", "objets:\n  \"water_bucket\": \"Seau d'eau\"\n  \"oak_door\": \"Porte en chêne\"\n");
        ecrire("SHHomes/articles.yml", "articles:\n  water_bucket:\n    achat: 2000\nvaleurs:\n  OAK_DOOR: 7\n");
        c.rafraichir();
        assertTrue(chercher("prix d'un seau d'eau").contains("SHHomes/articles.yml#articles.water_bucket (1 réglage) « Seau d'eau »"), chercher("prix d'un seau d'eau"));
        assertTrue(chercher("porte en chene").contains("SHHomes/articles.yml#valeurs"));
    }

    @Test
    void lesPetitesCapitalesDUnMenuSeCherchent() throws IOException {
        ecrire("SHHomes/menu.yml", "portee:\n  lore: \"&8ᴠᴏѕ ѕᴘᴀᴡɴᴇʀѕ ѕ'ᴀᴄᴛɪᴠᴇɴᴛ ᴅᴇ ᴘʟᴜѕ ʟᴏɪɴ.\"\nspawn:\n  monde: principal\n");
        c.rafraichir();
        // et un spawner n'est pas le spawn
        String t = chercher("activer mes spawneurs de loin");
        assertTrue(t.startsWith("SHHomes/menu.yml#portee") && t.contains("vos spawners s'activent de plus loin."), t);
        assertFalse(chercher("spawner").contains("#spawn"), chercher("spawner"));
    }

    @Test
    void uneSeuleLangueEstGardee() throws IOException {
        for (String l : List.of("fr_FR", "en_US", "de_DE")) {
            ecrire("SHHomes/lang/" + l + ".yml", "bonjour: Bienvenue " + l + "\n");
        }
        ecrire("SHHomes/textes/messages_en.properties", "salut=Welcome\n");
        c.rafraichir();
        String t = chercher("bonjour");
        assertTrue(t.contains("lang/fr_FR.yml") && !t.contains("en_US") && !t.contains("de_DE"), t);
        // seul fichier de textes du plugin : il compte, même en anglais
        assertTrue(chercher("welcome").contains("messages_en.properties#salut = Welcome"));
    }

    @Test
    void unJsonApproximatifSeLit() throws IOException {
        ecrire("SHHomes/table.json", "{\n\t\"exp\": {\n\t\t\"min\": 0\n\t}\n\t\"lots\": [ \"os\" ]\n}\n");
        c.rafraichir();
        assertEquals(Map.of(), c.resume().illisibles());
        assertTrue(lire("SHHomes/table.json#lots").contains("\"lots\": [ \"os\" ]"));
        ecrire("SHHomes/faute.yml", "a: 1\n  b: 2\n");
        c.rafraichir();
        assertEquals(Map.of("SHHomes/faute.yml", "ligne 2"), c.resume().illisibles());
        assertTrue(lire("SHHomes/faute.yml").startsWith("Fichier illisible, ligne 2"));
    }

    @Test
    void leSensVientDuTableauQuiRessembleLePlus() throws IOException {
        ecrire("SHHomes/quetes/vol.yml", "nom: Voler\nicone: FEATHER\netapes:\n  un:\n    type: marcher\n    quantite: 5\n");
        c.documentation(new Documentation(List.of(
                new Documentation.Page("shhomes-variables", "Variables", "", "| Clé | Rôle |\n|---|---|\n| `nom` | Le nom de la variable. |\n| `calcul` | La formule. |\n", true),
                new Documentation.Page("shhomes", "SHHomes", "Des maisons.", """
                        | Clé | Type | Par défaut | Rôle |
                        |---|---|---|---|
                        | `nom` | texte | obligatoire | Le nom montré aux joueurs. |
                        | `icone` | objet | PAPER | L'objet du menu. |

                        | Argument | Rôle |
                        |---|---|
                        | `type` | Ce qu'il faut faire. |
                        | `quantite` | Combien de fois. |
                        """, true))));
        c.rafraichir();
        String t = lire("SHHomes/quetes/vol.yml#nom");
        assertTrue(t.contains("Le nom montré aux joueurs. (par défaut : obligatoire)") && !t.contains("variable"), t);
        assertTrue(lire("SHHomes/quetes/vol.yml#etapes.un.quantite").contains("Combien de fois."));
        assertTrue(chercher("formule calcul").contains("doc:shhomes-variables#Présentation"));
    }

    @Test
    void laPageDUnPluginRetireLeDit() {
        c.documentation(new Documentation(List.of(new Documentation.Page("shvieux", "SHVieux", "Un ancien plugin.", "## Rôle\n\nIl lançait des feux d'artifice le samedi soir.\n", true))));
        c.rafraichir();
        assertTrue(chercher("feux d'artifice").contains("(Plugin absent des serveurs.)"));
    }

    @Test
    void unVoisinSeCherche() throws IOException {
        Path lobby = Files.createDirectory(plugins.resolve("_lobby"));
        Files.createDirectories(lobby.resolve("SHTab"));
        Files.writeString(lobby.resolve("SHTab/config.yml"), "titre: Bienvenue au lobby\n");
        c = catalogue(new Dossier("opale", plugins), new Dossier("lobby", lobby));
        c.rafraichir();
        assertFalse(chercher("bienvenue lobby").contains("SHTab"));
        assertTrue(c.chercher(new Catalogue.Demande(List.of("bienvenue lobby"), 5, Set.of(), "lobby", Catalogue.Public.EQUIPE)).startsWith("lobby:SHTab/config.yml#titre"));
        assertTrue(lire("lobby:SHTab/config.yml#titre").contains("titre: Bienvenue au lobby"));
    }

    @Test
    void rienHorsDesReglages() throws IOException {
        Files.writeString(plugins.resolveSibling("dehors.yml"), "cache: oui\n");
        ecrire("SHHomes/data/joueurs.yml", "cache: oui\n");
        ecrire("SHHomes/wins.yml", "cache: oui\n");
        ecrire("SHHomes/.cache/a.yml", "cache: oui\n");
        ecrire("SHHomes/4d3f2c1b-0000-4000-8000-000000000001.yml", "cache: oui\n");
        c.rafraichir();
        for (String r : List.of("SHHomes/../../dehors.yml", "../dehors.yml", "SHHomes/data/joueurs.yml", "SHHomes/wins.yml", "SHHomes-1.0.jar", "/etc/passwd",
                "SHHomes/./wins.yml", "SHHomes//wins.yml", "SHHomes/x/../wins.yml", "SHHomes/.cache/a.yml", "SHHomes/4d3f2c1b-0000-4000-8000-000000000001.yml")) {
            assertFalse(lire(r).contains("oui"), r);
        }
    }

    @Test
    void laPorteDemandeSaCle() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        Porte p = new Porte(port, "clef-de-test", () -> c, Logger.getLogger("essai"));
        try (HttpClient h = HttpClient.newHttpClient()) {
            String corps = "{\"demandes\":[\"nombre de homes\"],\"nombre\":3}";
            assertEquals(401, demander(h, port, "/chercher", corps, "autre").statusCode());
            HttpResponse<String> r = demander(h, port, "/chercher", corps, "clef-de-test");
            assertEquals(200, r.statusCode());
            assertTrue(r.body().startsWith("SHHomes/config.yml#limite = 5"));
            assertTrue(demander(h, port, "/lire", "{\"references\":[\"SHHomes/config.yml#limite\",\"SHHomes\"]}", "clef-de-test").body().contains("### SHHomes 1.0"));
            assertEquals(400, demander(h, port, "/lire", "pas du json", "clef-de-test").statusCode());
            assertEquals(404, demander(h, port, "/changer", "{}", "clef-de-test").statusCode());
            assertEquals(4, p.demandes());
        } finally {
            p.fermer();
        }
    }

    private static HttpResponse<String> demander(HttpClient h, int port, String chemin, String corps, String cle) throws Exception {
        return h.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + chemin)).header("Authorization", "Bearer " + cle)
                .POST(HttpRequest.BodyPublishers.ofString(corps)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
