<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHEntretien

*Entretien du serveur fait par le serveur lui-même : garde d'arrêt, purge du journal de la banque des îles, versions des plugins, alerte panne et catalogue de tous les réglages.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

L'entretien du serveur se fait à l'intérieur du serveur, sans tâche planifiée autour de lui : copier le dossier du serveur sur une autre machine suffit pour le garder.

Utilisé sur : **Opale** (tout), **lobby** et **login** (garde d'arrêt et alerte panne ; `banque-iles.active` et `versions.active` à `false`). Le catalogue des réglages est tenu par Opale, qui lit aussi les fichiers du lobby, du login et du proxy.

## Garde d'arrêt

Un fil regarde si le serveur s'arrête. Quand un arrêt dure plus de `garde-arret.secondes` (300 par défaut), par exemple un plugin bloqué pendant sa désactivation, la JVM est coupée et le script de lancement du serveur le relance. Le fil voit l'arrêt commencer quel que soit l'ordre de désactivation des plugins : il agit même quand le plugin bloqué est désactivé avant SHEntretien. Une sauvegarde (`save-all`) ou un rechargement en cours de jeu n'est pas un arrêt : la garde ne regarde que l'arrêt lui-même.

Un arrêt long n'est pas toujours bloqué. Avant de couper, la garde regarde si le serveur écrit encore sur le disque (mondes à enregistrer, fichiers d'un plugin) : tant que c'est le cas, elle attend et le dit en console, au plus jusqu'à `garde-arret.secondes-sauvegarde` (1800).

Avant de couper, la garde écrit `arret-bloque.yml` : le plugin en cause (celui dont le `onDisable` est sur le fil principal), la ligne de code et les piles du fil principal et des fils des plugins. Au démarrage suivant, la console le redit et l'alerte panne l'envoie au staff ; le fichier devient `arret-bloque-dernier.yml`.

## Journal de la banque des îles

SuperiorSkyblock2 écrit chaque dépôt automatique dans le journal de la banque de l'île (sans joueur : les ventes des coffres en mode île, plusieurs milliers par jour). À chaque démarrage, avant que SuperiorSkyblock2 n'ouvre sa base (SHEntretien est chargé avant lui), les dépôts automatiques plus vieux que `banque-iles.garder-heures` sont effacés, par lots, pendant au plus `banque-iles.secondes-max` secondes. Les dépôts et les retraits des joueurs ne sont jamais touchés. Chargé à chaud pendant que SuperiorSkyblock2 tourne, SHEntretien ne purge pas : la purge attend le démarrage suivant.

## Compatibilité avec la version du jeu

Un appel qui n'existe plus dans une nouvelle version du jeu ne plante qu'au moment où il est fait, parfois des semaines après la mise à jour. Après un changement de version du serveur ou d'un plugin, le plugin lit le code compilé des plugins de `compat.plugins` et cherche chaque appel dans les classes du serveur et des autres plugins. Rien n'est chargé ni lancé, la lecture se fait hors des fils du jeu (environ deux secondes pour cent plugins). La console donne :

- **ce qui n'existe plus** : le plugin, ce qu'il appelle et l'endroit du code. Il faut une mise à jour de ce plugin ;
- **ce qui disparaîtra bientôt** : les fonctions que l'API annonce comme retirées. Rien ne presse.

Un appel que le plugin entoure déjà d'un `catch`, un lien vers un plugin absent et les anciens noms que le serveur remet lui-même à jour ne sont pas signalés. Un jar illisible est nommé et sauté, le reste est lu. `compat.txt` retient ce qui a été lu : sans changement, rien n'est refait.

## Fautes d'un fichier rechargé

Quand un membre du staff recharge un plugin en jeu, les avertissements que ce plugin écrit en console pendant le rechargement (option mal écrite, valeur du mauvais genre, nom inconnu) lui sont montrés dans le chat. Permission `shentretien.admin.reglages`.

## Alerte panne

Quand une erreur **nouvelle** apparaît dans la console, le staff reçoit un seul message Discord. Rien n'est envoyé quand il n'y a rien de neuf : jamais de rapport régulier.

- **Ce qui est lu** : les lignes ERROR et FATAL, les avertissements écrits avec une exception, et tous les avertissements des plugins dont le nom commence par une entrée de `pannes.nos-plugins`. L'écoute est posée au chargement de SHEntretien, donc avant l'activation des autres plugins ; elle ne fait que mettre la ligne dans une file, tout le reste se passe sur un fil à part. Une erreur imprimée ligne par ligne par `printStackTrace()` n'est pas lue.
- **Ce qui reconnaît une erreur** : avec une exception, le plugin, l'exception d'origine et les trois premières lignes de pile qui appartiennent à un plugin (jamais le numéro de ligne, qui change à chaque version). Sans exception, ou sans aucun plugin dans la pile, le texte sans ce qui varie : nombres, UUID, pseudos des joueurs connectés ou partis depuis moins de dix minutes, coordonnées, adresses.
- **Mémoire** (`pannes.yml`, écrit par le plugin) : première et dernière fois, nombre de fois, version du plugin, endroit du code. Elle survit aux redémarrages : une erreur connue le reste, une erreur pas encore signalée l'est après le démarrage. Une erreur qui n'est plus arrivée depuis `oublier-jours` est oubliée et redevient nouvelle.
- **Retour** : une erreur déjà signalée l'est de nouveau quand elle revient après une mise à jour de son plugin (pour une erreur du serveur, après une nouvelle construction de son jar), ou après `silence-jours` jours entiers sans elle (7). Ces revenues sont réunies pendant `revenues-regrouper-minutes` (60) pour partir en un seul message ; une erreur jamais vue n'attend pas et les emporte avec elle.
- **Le message** part `regrouper-secondes` après la première erreur nouvelle, jamais avant `apres-demarrage-secondes` après un démarrage, et au plus toutes les `intervalle-minutes`. Il donne le serveur, le plugin et sa version, la première ligne (200 caractères), l'endroit du code et le nombre de fois, pour `par-message` erreurs au plus ; les autres y sont comptées. Discord injoignable : rien n'est perdu, l'envoi est réessayé de plus en plus lentement.
- **Première mise en route** : tout ce qui arrive pendant `apprentissage-heures` est appris sans être signalé, et un seul message en donne le nombre à la fin.
- **Jamais dans un message** : adresse IP, mot de passe, jeton, adresse mail, chemin et paramètres d'une adresse, ni ce qu'un joueur a tapé (derrière une commande, dans le chat, sur un panneau ou dans une fenêtre).
- **Avalanche d'erreurs** : 4 096 lignes au plus attendent d'être lues, coupées à 4 000 caractères ; au-delà, elles sont seulement comptées (`/shentretien statut`).
- **Gardées sans carte** (`pannes.ecartes`), avec leur raison dans `/shentretien pannes` : une erreur pendant une commande tapée à la console ou par un joueur qui a `shentretien.equipe` ; pendant l'arrêt du serveur ou dans les secondes qui suivent la désactivation d'un plugin, les restes connus d'un plugin qu'on éteint (`arret-et-rechargement`) ; les lignes de `lignes`. La même erreur arrivée en dehors de ces moments part comme une nouvelle. Un plugin qui ne démarre pas est toujours signalé (`toujours-signaler`). Une commande lancée par un plugin (récompense, tâche planifiée, menu) n'est pas une commande de l'équipe.
- **Service extérieur muet un instant** (`pannes.passageres`) : le site, le bot ou Discord qui ne répond pas une fois se rattrape au coup suivant. L'erreur reste dans la liste et n'est signalée que si elle est arrivée à `fois` minutes différentes en `minutes` (5 en 60).
- **Bruits connus** : `pannes.ignores` (expressions régulières) et `/shentretien pannes ignorer <n>`.

Coût mesuré : rien sur une ligne INFO, 0,05 µs par erreur sur le fil qui l'écrit. Le fil de l'alerte y passe ensuite 9 µs pour une exception ou un message déjà vu, 60 µs pour un message qui change à chaque fois.

## Catalogue des réglages

Tout ce que le serveur sait de lui-même, cherchable en quelques millisecondes : chaque réglage de chaque plugin avec sa valeur et son sens, la documentation du staff et les commandes. L'équipe y cherche en jeu, les IA (Jake par SHGuard, Claude Code) par un accès réservé à la machine.

- **Rien à déclarer.** Le plugin regarde le dossier des plugins toutes les `catalogue.regarder-secondes` (30) : un plugin ajouté y entre avec ses réglages et ses commandes, un plugin dont le jar est retiré en sort, même s'il laisse son dossier. Seuls les fichiers changés sont relus.
- **Ce qui est lu** : les `.yml`, `.yaml`, `.json` et `.properties` des plugins qui ont un jar. Des textes livrés en plusieurs langues comptent une fois, en français, sinon en anglais. Les données des joueurs sont écartées : dossiers et fichiers de `dossiers-exclus` et `fichiers-exclus`, fichier nommé par un UUID ou qui en est plein. Un fichier que son plugin change sans arrêt passe après les autres et n'est indexé que toutes les dix minutes ; ce qui s'en lit est toujours du moment.
- **D'où vient le sens d'un réglage** : ses commentaires, l'en-tête du fichier et les tableaux de la documentation (`catalogue.documentation`, lue dans la base du site). La lecture donne aussi ce que l'équipe a changé par rapport au fichier du jar, et la commande qui applique un changement.
- **La recherche** connaît le pluriel, les synonymes de `synonymes` (« thune », « gen »), une faute de frappe, et le nom français des objets du jeu : « seau d'eau » trouve `water_bucket`.
- **Aucun secret n'en sort** : mots de passe, clés, jetons, webhooks et adresses IP sont masqués d'après leur nom et leur forme, quel que soit le plugin. Une réponse faite pour un joueur tait en plus tout fichier ou réglage dont le nom contient un mot de `tus-aux-joueurs` (secret, chance, poids…).
- **Une référence** s'écrit `Plugin/fichier.yml#chemin.du.reglage`, `Plugin` seul (son rôle, ses fichiers, ses commandes), `doc:page#Titre` ou `commande:/nom` ; celle d'un serveur de `voisins` commence par son nom (`lobby:SHTab/config.yml#…`).
- **Accès des IA** (`acces-ia`) : `POST http://127.0.0.1:<port>/chercher` et `/lire`, en JSON, avec l'en-tête `Authorization: Bearer <clé>`. Seule la machine y a accès, en lecture seule. La clé est tirée au hasard et écrite dans `config.yml` à la première ouverture. `port: 0` ferme l'accès.
- **Coût** : tout se passe sur un fil à part, le fil du jeu ne donne que la table des commandes. Environ 50 Mo pour 230 plugins de quatre serveurs, une demi-minute de lecture étalée après le démarrage, puis 0,15 s par regard.

## Dépendances

- Aucune. Les pilotes SQLite et MySQL et log4j sont ceux du serveur.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shentretien chercher <mots>` | — | Les réglages, pages de la documentation et commandes qui parlent de ces mots, dans tous les plugins. Un clic lit le réglage. | `shentretien.admin.chercher` |
| `/shentretien lire <référence>` | — | Un réglage trouvé : ce qui est écrit, son sens, ce que l'équipe y a changé, comment l'appliquer. Un nom de plugin seul donne sa fiche. | `shentretien.admin.lire` |
| `/shentretien statut` | — | Ce que la purge a fait au démarrage, l'état de la garde d'arrêt, des versions, de l'alerte panne et du catalogue. | `shentretien.admin.statut` |
| `/shentretien versions [version]` | — | Lit les jars et dit quels plugins demandent une mise à jour, pour la version du serveur ou celle demandée. | `shentretien.admin.versions` |
| `/shentretien compat` | — | Refait le contrôle de compatibilité : ce que nos plugins appellent et qui n'existe plus dans cette version du jeu. | `shentretien.admin.compat` |
| `/shentretien pannes` | — | Les dernières erreurs de la console, avec leur numéro (détail au survol et au clic). | `shentretien.admin.pannes` |
| `/shentretien pannes voir <n>` | — | Le détail d'une erreur : première ligne, pile, nombre de fois, dates. | `shentretien.admin.pannes` |
| `/shentretien pannes ignorer <n>` | — | Ne plus jamais signaler cette erreur ; la même commande la surveille de nouveau. | `shentretien.admin.pannes.ignorer` |
| `/shentretien pannes test` | — | Envoie un exemple sur Discord et dit s'il est parti. | `shentretien.admin.pannes.test` |
| `/shentretien reload` | — | Relit `config.yml` et `messages.yml`, relance la garde et règle l'alerte panne. Un fichier illisible ne change rien : le message donne le fichier et l'erreur. La purge suivante a lieu au prochain démarrage. | `shentretien.admin.reload` |

`/shentretien` marche aussi depuis la console. Sans argument, il rappelle les sous-commandes que l'on a le droit d'utiliser.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shentretien.admin` | Toute l'administration (parent des permissions suivantes). | `op` |
| `shentretien.admin.chercher` | `/shentretien chercher`. | `op` |
| `shentretien.admin.lire` | `/shentretien lire`. | `op` |
| `shentretien.admin.statut` | `/shentretien statut`. | `op` |
| `shentretien.admin.versions` | `/shentretien versions`. | `op` |
| `shentretien.admin.compat` | `/shentretien compat`. | `op` |
| `shentretien.admin.reglages` | Lire dans le chat les fautes d'un fichier qu'on vient de recharger. | `op` |
| `shentretien.admin.pannes` | `/shentretien pannes` et `pannes voir`. | `op` |
| `shentretien.admin.pannes.ignorer` | `/shentretien pannes ignorer`. | `op` |
| `shentretien.admin.pannes.test` | `/shentretien pannes test`. | `op` |
| `shentretien.admin.reload` | `/shentretien reload`. | `op` |
| `shentretien.equipe` | Membre de l'équipe : une erreur provoquée par sa commande ne fait pas de carte. À donner au groupe du staff le plus bas. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHEntretien/
├── <a href="src/main/resources/config.yml">config.yml</a>     garde d'arrêt, purge du journal de la banque des îles, versions, alerte panne, catalogue, accès des IA
├── <a href="src/main/resources/messages.yml">messages.yml</a>   textes de /shentretien et des messages Discord de l'alerte panne
├── compat.txt     versions déjà contrôlées, écrit par le plugin (le supprimer refait le contrôle au démarrage)
└── pannes.yml     les erreurs déjà vues, écrit par le plugin (le supprimer fait recommencer l'apprentissage)
</pre>

Les options nouvelles d'une version s'ajoutent seules aux fichiers du serveur.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

Le catalogue s'essaie sans serveur, sur un vrai dossier `plugins/` : `EssaiCatalogue` (dossier des tests) cherche, lit, compte et mesure.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
