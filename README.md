<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHEntretien

*Entretien du serveur fait par le serveur lui-même : garde d'arrêt et purge du journal de la banque des îles.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

L'entretien du serveur se fait à l'intérieur du serveur, sans tâche planifiée autour de lui : copier le dossier du serveur sur une autre machine suffit pour le garder.

Utilisé sur : **Opale**.

## Garde d'arrêt

Un fil regarde si le serveur s'arrête. Quand un arrêt dure plus de `garde-arret.secondes` (300 par défaut), par exemple un plugin bloqué pendant sa désactivation, la JVM est coupée et le script de lancement du serveur le relance. Le fil voit l'arrêt commencer quel que soit l'ordre de désactivation des plugins : il agit même quand le plugin bloqué est désactivé avant SHEntretien. Un arrêt normal finit bien avant et n'est jamais touché.

## Journal de la banque des îles

SuperiorSkyblock2 écrit chaque dépôt automatique dans le journal de la banque de l'île (sans joueur : les ventes des coffres en mode île, plusieurs milliers par jour). À chaque démarrage, avant que SuperiorSkyblock2 n'ouvre sa base (SHEntretien est chargé avant lui), les dépôts automatiques plus vieux que `banque-iles.garder-heures` sont effacés, par lots, pendant au plus `banque-iles.secondes-max` secondes. Les dépôts et les retraits des joueurs ne sont jamais touchés. Chargé à chaud pendant que SuperiorSkyblock2 tourne, SHEntretien ne purge pas : la purge attend le démarrage suivant.

## Dépendances

- Aucune. Le pilote SQLite est celui du serveur.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shentretien statut` | — | Ce que la purge a fait au démarrage et l'état de la garde d'arrêt. | `shentretien.admin.statut` |
| `/shentretien reload` | — | Relit `config.yml` et `messages.yml` et relance la garde. Un fichier illisible ne change rien : le message donne le fichier et l'erreur. La purge suivante a lieu au prochain démarrage. | `shentretien.admin.reload` |

`/shentretien` marche aussi depuis la console. Sans argument, il rappelle les sous-commandes que l'on a le droit d'utiliser.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shentretien.admin` | Toute l'administration (parent des deux permissions suivantes). | `op` |
| `shentretien.admin.statut` | `/shentretien statut`. | `op` |
| `shentretien.admin.reload` | `/shentretien reload`. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHEntretien/
├── <a href="src/main/resources/config.yml">config.yml</a>     garde d'arrêt, purge du journal de la banque des îles
└── <a href="src/main/resources/messages.yml">messages.yml</a>   textes de /shentretien
</pre>

Les options nouvelles d'une version s'ajoutent seules aux fichiers du serveur.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
