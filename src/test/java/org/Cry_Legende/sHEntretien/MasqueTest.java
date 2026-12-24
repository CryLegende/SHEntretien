package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rien de secret ne sort du serveur dans un message. */
class MasqueTest {

    private static void masque(String attendu, String texte) {
        assertEquals(attendu, Masque.masquer(texte));
    }

    @Test
    @DisplayName("adresses IP, avec ou sans port")
    void adressesIp() {
        masque("Connexion de /<ip> refusée", "Connexion de /82.64.10.2:51234 refusée");
        masque("Hôte <ip>.", "Hôte 188.40.89.176.");
        masque("de /<ip> et <ip>", "de /[2a01:e0a:1b2:c3d0:1:2:3:4]:51234 et 2a01:e0a::12");
        masque("<ip>", "0:0:0:0:0:0:0:1");
    }

    @Test
    @DisplayName("mots de passe et jetons nommés")
    void motsDePasse() {
        masque("password=*** refusé", "password=BSx7eFd refusé");
        masque("{\"token\": ***}", "{\"token\": \"abc.def\"}");
        masque("mot-de-passe: *** lu", "mot-de-passe: 'azerty 123' lu");
        masque("db.password = ***, base", "db.password = azerty, base");
        masque("Authorization: ***", "Authorization: abcdef");
        masque("Bearer *** refusé", "Bearer abcdef.ghijkl refusé");
        masque("clé API : ***", "clé API : 12ab34");
        masque("Access denied for user 'Serveur'@'<ip>' (using password: ***)", "Access denied for user 'Serveur'@'127.0.0.2' (using password: YES)");
    }

    @Test
    @DisplayName("jetons sans nom, mais ni un UUID, ni un nom de classe ou de fichier")
    void jetons() {
        // forme d'un jeton de bot Discord, inventé et écrit en morceaux : GitHub refuse un dépôt qui en contient un entier
        masque("jeton *** refusé", "jeton " + String.join(".", "MTk4NjIyNDgz" + "NDcxOTI1MjQ4", "Ab1" + "Cd2", "Zn4jm1XV" + "W7vRze4b7C" + "q4se7kKWs") + " refusé");
        masque("*** x", "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90 x");
        masque("*** x", "3fa94b1c77d0e2a19b8c4d5e6f708192 x");
        for (String garde : List.of("6f1ed002-ab51-3c41-9f2a-0d7c8a4b1e55 absente", "org.Cry_Legende.sHEntretien.AlertePannes$Interne12",
                "nouvel-an-chinois-2027-decorations-lot2.yml", "net.minecraft.v1_21_R3_CraftEnchantmentTable", "Solde de 1 250 000,50 à 14:02:33",
                "%shguide_objectif% illisible", "SHGuide v2.5.0")) {
            masque(garde, garde);
        }
    }

    @Test
    @DisplayName("une adresse ne garde que son hôte")
    void adressesCompletes() {
        masque("POST https://discord.com/… : 404", "POST https://discord.com/api/webhooks/123/AbC-dEf_1 : 404");
        masque("jdbc:mariadb://<ip>/… injoignable", "jdbc:mariadb://127.0.0.1:3306/Opale?user=x&password=y injoignable");
        masque("(https://skyhand.fr/…)", "(https://skyhand.fr/vote?jeton=abc)");
        masque("mongodb://hote.fr/…", "mongodb://admin:azerty@hote.fr/base");
        masque("https://hote.fr", "https://admin:azerty@hote.fr");
        masque("écrire à <mail>", "écrire à prenom.nom@exemple.fr");
    }

    @Test
    @DisplayName("ce qu'un joueur a tapé derrière une commande")
    void commandes() {
        masque("Unhandled exception executing 'login …' in org.bukkit.command.PluginCommand", "Unhandled exception executing 'login azerty' in org.bukkit.command.PluginCommand");
        masque("Unhandled exception executing 'msg …' in x", "Unhandled exception executing 'msg Bob j'arrive' in x");
        masque("Unhandled exception executing command 'login' in plugin AuthMe v5", "Unhandled exception executing command 'login' in plugin AuthMe v5");
        masque("commande /register …", "commande /register azerty azerty");
        masque("Command exception: /msg …", "Command exception: /msg Bob un secret");
        masque("'/msg …' threw an exception", "'/msg Bob j'ai un secret' threw an exception");
        masque("Signed command mismatch between server and client ('msg …'): got [a] from client, but expected [b]",
                "Signed command mismatch between server and client ('msg Bob un secret'): got [a] from client, but expected [b]");
    }

    @Test
    @DisplayName("toute commande, pas seulement celles d'une liste : un alias de plus ne laisse rien passer")
    void touteCommande() {
        for (String nom : List.of("/changepw", "/chpwd", "/login", "/authme:login", "/msg", "/défi", "/vip+", "//set")) {
            masque("refus de " + nom + " …", "refus de " + nom + " azerty l'autre \"moitié\"");
        }
        masque("(/chpwd …", "(/chpwd ancien nouveau) : base injoignable");
        for (String garde : List.of("/skyhand/serveurs/opale/plugins/SHGuide/config.yml (droits refusés)", "http://localhost injoignable", "lecture et/ou écriture ratée",
                "la commande /spawn", "</gras> pas fermé", "24/12 à 6 h", "reste / total faux")) {
            masque(garde, garde);
        }
    }

    @Test
    @DisplayName("une phrase de nos plugins garde la raison qu'elle donne après une commande, jamais un mot de passe")
    void phraseDeNosPlugins() {
        LecteurPannes lecteur = new LecteurPannes(Set.of()::contains, journal -> journal.startsWith("SH"));
        LecteurPannes.Plugins aucun = new LecteurPannes.Plugins(Map.of(), Map.of(), "26.4");
        for (String phrase : List.of("menus.yml illisible, rien n'est affiché tant qu'il n'est pas corrigé (puis /shtab reload) : ligne 12 : un guillemet ouvert et jamais refermé",
                "/money est pris par un autre plugin : le menu s'ouvre seulement avec /shmoney:money.",
                "Niveau non écrit en base, à reposer : /shameliorations niveau Bob fours 4")) {
            assertEquals(phrase, lecteur.lire(new LigneConsole("x", "ERROR", "SHTab", phrase, null), aucun).texte());
            assertFalse(lecteur.lire(new LigneConsole("x", "ERROR", "AutrePlugin", phrase, null), aucun).texte().contains(phrase));
        }
        for (String nom : List.of("/login", "/changepw", "/chpwd", "/authme:login")) {
            assertEquals("refus de " + nom + " …", lecteur.lire(new LigneConsole("x", "ERROR", "SHUnregisterMe", "refus de " + nom + " azerty", null), aucun).texte());
        }
        assertFalse(lecteur.lire(new LigneConsole("x", "ERROR", "SHGuide", "Échec", new IllegalStateException("/msg Bob un secret")), aucun).texte().contains("secret"));
    }

    @Test
    @DisplayName("ce qu'un joueur a tapé, dans le paquet que le serveur recopie quand il échoue")
    void paquets() {
        masque("Failed to handle packet ServerboundChatCommandPacket[…]", "Failed to handle packet ServerboundChatCommandPacket[command=msg Bob un secret], suppressing error");
        masque("Failed to handle packet ServerboundCustomClickActionPacket[…]",
                "Failed to handle packet ServerboundCustomClickActionPacket[id=shlogin:entrer, payload=Optional[{champ:\"azerty\"}]], suppressing error");
        masque("Received class net.minecraft.network.protocol.game.ServerboundChatPacket that couldn't be processed",
                "Received class net.minecraft.network.protocol.game.ServerboundChatPacket that couldn't be processed");
    }

    @Test
    @DisplayName("le message Discord d'une panne qui contient tout cela n'en montre rien")
    void dansLeMessage() {
        LecteurPannes lecteur = new LecteurPannes(Set.of()::contains, journal -> journal.startsWith("SH"));
        LecteurPannes.Lecture l = lecteur.lire(new LigneConsole("x", "ERROR", "SHMoney", "Unhandled exception executing 'login Secret1' in SHMoney",
                new IllegalStateException("jdbc:mysql://root:Secret2@10.0.0.5:3306/base?password=Secret3 token=Secret4 depuis 82.64.10.2")),
                new LecteurPannes.Plugins(Map.of(), Map.of(), "26.4"));
        assertTrue(l.texte().contains("jdbc:mysql://<ip>/…"), l.texte());
        for (String secret : List.of("Secret", "10.0.0.5", "82.64", "root")) {
            assertFalse(l.texte().contains(secret), secret + " dans " + l.texte());
        }
        String long_ = lecteur.lire(new LigneConsole("x", "ERROR", "SHMoney", "a".repeat(190) + " \uD83D\uDD25\uD83D\uDD25\uD83D\uDD25\uD83D\uDD25\uD83D\uDD25\uD83D\uDD25", null),
                new LecteurPannes.Plugins(Map.of(), Map.of(), "26.4")).texte();
        assertTrue(long_.length() <= 200 && long_.endsWith("…") && !Character.isHighSurrogate(long_.charAt(long_.length() - 2)), "200 caractères, émoji entier");
    }
}
