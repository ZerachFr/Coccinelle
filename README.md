# Deck Android — projet natif 0.2

Ce dépôt contient le projet Android natif de Deck, ainsi qu'une compilation automatique de l'APK par GitHub Actions. Il est séparé du site PWA : le dossier `android/` et le workflow peuvent être ajoutés au dépôt GitHub `Coccinelle` sans supprimer les fichiers du site existant.

## Ce qui est prévu dans cette base

- Deux pages horizontales : **Musique** (bleu) et **Navigation** (violet), avec balayage gauche/droite.
- Huit touches par page ; appui court pour ouvrir le contenu, appui long pour choisir ce qui est chargé.
- Bibliothèque musicale indépendante des huit disques.
- Bibliothèque GPS indépendante des huit touches de navigation : une destination peut être placée sur plusieurs touches.
- Chaque destination conserve son nom, son adresse, son application de guidage, son lien ABRP et son image indépendamment du choix Maps / Waze / ABRP.
- Images choisies depuis le téléphone, recadrées au carré et enregistrées dans le stockage privé de l'application ; l'image appartient à l'élément de bibliothèque, pas à l'emplacement.
- Deux widgets Android natifs : un widget Musique et un widget Navigation, chacun avec huit touches.
- Données locales, sans compte Claude ni serveur.
- Bibliothèques vierges au premier démarrage : aucun lien de playlist ni aucune adresse personnelle n'est embarqué dans le code ou publié sur GitHub.

## Générer et mettre à jour l’APK sans Android Studio

**Pour une installation durable sur le téléphone, ne pas utiliser les artefacts debug.** Les tests debug utilisent une clé Android éphémère créée par le runner GitHub, ce qui empêche Android de mettre à jour une précédente installation signée avec une autre clé. Voir [Mises à jour Android et signature permanente](docs/installable-apk.md) pour la configuration initiale unique.

Le workflow **Build Coccinelle APK** produit l’APK durable : même identifiant `fr.deckandroid.app`, numéro de version croissant à chaque nouvelle exécution (`github.run_number` de ce workflow unique), même certificat permanent contrôlé avant le dépôt de l’artefact. Après configuration, il suffit d’ouvrir Actions, de déclencher manuellement ce workflow sur la branche de travail voulue et de télécharger l’artefact `Coccinelle-installable-…`. Rien n’est publié comme GitHub Release.

**Debug CI** et **Coccinelle Android UI regression tests** restent indépendants et n’ont besoin d’aucune clé de signature permanente. Ils compilent et testent uniquement la branche de travail.

## Versions de construction

- JDK 17
- Gradle 8.13
- Android Gradle Plugin 8.13.2
- Kotlin 2.2.21
- Android compile SDK 36, cible 35, minimum Android 8.0 (API 26)

## Limites à connaître

- L'APK produit par GitHub Actions est un APK **debug** installable pour les essais, pas une version publiée/signée pour le Play Store.
- YouTube Music s'ouvre sur le lien de la playlist ; l'application ne peut pas forcer de façon fiable la lecture automatique.
- ABRP est ouvert uniquement avec un lien HTTPS ABRP que tu as fourni. Le projet ne fabrique pas de lien ABRP à partir d'une adresse.
- Les widgets sont des widgets d'écran d'accueil Android. Ce n'est pas une intégration Android Auto.
- Le projet est un premier socle natif à compiler et tester sur le téléphone. La compilation finale dépendra aussi de la disponibilité des versions Gradle/AndroidX sur les dépôts Google au moment du build.

## Données et images

Les playlists, destinations, associations aux touches et images sont conservées dans les données privées de l'application. Les données personnelles ne sont pas incluses dans le dépôt GitHub. Désinstaller l'application peut supprimer ces données. L’export ZIP inclut les bibliothèques, les emplacements, les images, les fichiers audio locaux pris en charge, les réglages et le carnet. L’import reconnaît aussi les anciennes sauvegardes JSON v1 avec pochettes Base64, sans utiliser les chemins absolus du téléphone d’origine. Une copie de sécurité ZIP est créée avant restauration ; les notes existantes sont conservées et regroupées en cas de carnet différent. Toujours exporter une sauvegarde avant de changer de version, en particulier si Android refuse une mise à jour à cause d’une signature différente.

## Carnet d’améliorations

Le bouton **✎ Carnet** est accessible sur les pages Musique, Navigation et dans leurs bibliothèques. Le texte est enregistré progressivement dans le stockage privé de Coccinelle. Quand tu prépares une mise à jour, les commandes **Copier**, **Partager** (sélecteur d’app Android) ou **Exporter** (fichier UTF-8) permettent de transmettre le texte regroupé, uniquement à ton initiative. Rien n’est envoyé automatiquement et les notes restent dans le carnet après l’action.

Le carnet fait partie des sauvegardes ZIP. Restaurer une sauvegarde plus ancienne sans carnet conserve les notes actuelles ; si deux carnets différents sont présents, ils sont regroupés afin de ne perdre aucune idée.

## Raccourcis audio

YouTube Music tente de compléter les champs vides à partir de l'en-tête de la playlist ou de l'album, et ne remplace jamais un titre ni une pochette déjà renseignés. Le bouton **Compléter titre et pochette** permet de faire l'essai avant l'enregistrement. Cette récupération sans connexion dépend des données publiques disponibles sur YouTube Music ; une playlist privée ou une réponse indisponible doit être complétée manuellement. Aucun accès au compte YouTube n'est demandé.

Les widgets et l'écran Musique utilisent le même lanceur : Pocket Casts s'ouvre sur son application, Audible essaie d'ouvrir le lien facultatif dans l'application si Android le permet et les fichiers locaux utilisent le sélecteur de lecteurs Android. Coccinelle ne peut pas garantir la reprise automatique d'un média ou de la file Up Next des applications tierces.

## Retours des essais sur téléphone

- Dans les grands widgets, toucher le titre/bordure ouvre la page Musique ou Navigation correspondante, même si Coccinelle est déjà ouverte. Les touches chargées gardent leurs propres raccourcis ; en format compact, la touche unique reste le raccourci.
- Le bouton « Carnet d’améliorations » est visible en haut des pages et bibliothèques, sous la barre système. La version installée apparaît à sa gauche (version d’essai suffixée `-widget2`).
- L’ouverture audio du widget passe par Coccinelle, qui transmet un URI FileProvider avec les droits de lecture au sélecteur Android. Un fichier inaccessible affiche un message ; une application de lecture compatible est nécessaire.
- Un appui long sur une destination affectée permet de choisir son navigateur puis de changer/libérer l’emplacement. Le navigateur est un réglage de la destination dans la bibliothèque, donc commun à tous les emplacements qui l'utilisent. ABRP nécessite un lien enregistré, Maps/Waze une adresse.

## Lecteur externe, playlists locales et TuneIn

Coccinelle reste une télécommande : aucune lecture interne n’est imposée. Dans la bibliothèque Musique, modifier ou créer une fiche de fichier local et toucher **Choisir le lecteur** avant de partir. Les lecteurs Android capables de recevoir le type MIME du fichier sont listés avec leur nom. La fiche conserve le package et l'activité précise ; le widget transmet ensuite directement le fichier au lecteur configuré, sans sélecteur Android ni dépendance à son callback. Le lecteur garde ses propres fonctions, dont Android Auto s'il les possède. Coccinelle ne crée pas une application audio Android Auto et ne garantit pas qu'un lecteur tiers démarre effectivement la lecture.

Une fiche **Playlist locale** accepte jusqu'à 200 fichiers : ajout multiple, ordre éditable et retrait sans suppression des fichiers source. Coccinelle génère une liste M3U d'URI `content://`, transmet l'ensemble au lecteur et accorde uniquement à celui-ci les droits de lecture sur la liste et les pistes. Les lecteurs qui déclarent des types compatibles sont proposés, mais certains ne prennent pas en charge les playlists M3U à URI Android : tester à l'arrêt, avant de partir. Si un lecteur est absent/incompatible ou un fichier manque, le widget affiche un message et ne lance pas un autre lecteur par surprise. Les fiches, ordre, choix et fichiers sont inclus dans le ZIP ; la restauration prépare les gros fichiers sur disque plutôt que de charger la bibliothèque entière en RAM.

Une fiche **Radio TuneIn** reçoit le lien partagé depuis la station ([aide TuneIn](https://help.tunein.com/fr/support/solutions/articles/151000172247-comment-partager-ce-que-j-%C3%A9coute-depuis-l-application-de-tunein-)). Elle ouvre le lien de station dans l'application standard ou Pro si Android la déclare compatible, sinon via le navigateur. TuneIn décide si la station démarre immédiatement : aucune API publique de lecture forcée n'est présumée.

Pocket Casts : Coccinelle ouvre son application puis lui envoie sa [commande de reprise officiellement documentée](https://support.pocketcasts.com/knowledge-base/third-party-integration/) (`au.com.shiftyjelly.pocketcasts.action.PLAY`), uniquement à son package. Le [receiver Pocket Casts](https://github.com/Automattic/pocket-casts-android/blob/main/modules/services/repositories/src/main/java/au/com/shiftyjelly/pocketcasts/repositories/playback/PlayerBroadcastReceiver.kt) reprend la file en cours. Aucun bouton média global n'est envoyé. Si Android ou Pocket Casts refuse la reprise, l'application reste ouverte.

## Widget multimédia (version légère)

Troisième widget Android 4 × 3, redimensionnable, teinte du système (Material You dès Android 12). Les quatre pastilles sélectionnent YouTube Music, Pocket Casts, Audible ou Google Home sans les ouvrir ; la carte centrale affiche l'icône et le nom de l'application choisie, puis l'ouvre si on la touche. Chaque widget garde sa sélection indépendamment des autres. Google Home est un gestionnaire d'appareils, Shazam s'ouvre directement. Aucun accès aux notifications ni microphone.

Les boutons précédent, lecture/pause et suivant envoient les touches multimédias publiques d'Android, comme une télécommande. Android détermine leur destinataire indépendamment de la pastille sélectionnée ; Coccinelle ignore quelle application et quel média sont actifs. Pas de titre, pochette, progression ni garantie de saut de durée ou de chapitre. Le lecteur peut ignorer les touches, notamment en absence de session, Cast ou arrêt forcé.

Ajouter depuis Réglages Coccinelle → Widget multimédia ou par appui long sur l'écran d'accueil. Les autres widgets, playlists, destinations, sauvegardes et réglages restent inchangés. Le widget complet (lecture de MediaSession après consentement) reste dans l'historique signé 0.3.118, non distribué tant que son examen Play Protect est en cours.

## Widget Réveil Courrier (usage personnel)

Widget indépendant, redimensionnable 4 × 3, liste déroulante. Il ne consulte que la page publique https://www.courrierinternational.com/reveil depuis le téléphone, avec un agent utilisateur explicite et sans compte, cookies, identifiants, proxy, service d'IA ni accès aux articles fermés. Seuls les titres visibles du sommaire confirmés par les titres de la même édition, sa date et les liens publics sont conservés dans le cache privé de l'appareil (exclu de la sauvegarde et supprimé avec le dernier widget). Pas de texte d'article ni de logo du journal ou redistribution. Au plus six miniatures (128 px de côté maximal) d'images visibles, publiquement servies par le domaine éditeur et associées sans ambiguïté au titre : aucun original conservé, aucun autre site ni URL inventée, requêtes espacées d'au moins 10 s et arrêt si refus serveur. Pas d'image si incertaine. La page originale est toujours accessible en touchant l'en-tête. Les titres ouvrent dans le navigateur HTTPS (plutôt que le raccourci d'application pouvant perdre les ancres) le lien d'article ou l'ancre d'édition vérifiée ; à défaut la ligne indique « Ouvrir l’édition ». Un clic qui ouvre le navigateur marque localement le titre « Consulté », jamais « Lu » ; cet état est lié au titre et à la date d’édition, sans suivi extérieur. Un lien relatif de l'édition non datée n'est pas réutilisé comme ancre après un changement de date.

Actualisation automatique au plus une fois par jour après 06 h (heure de Paris), sous réserve du réseau et de la planification Android ; un contrôle périodique vérifie seulement l'éligibilité. Le bouton ↻ peut relancer une consultation manuelle après 10 min minimum ; les refus/limitations serveur sont respectés sans contournement. Si l'édition ou la structure ne peut pas être vérifiée, le widget affiche la dernière édition connue avec sa date ou un lien simple, jamais des titres générés ou de l'actualité générique. Ce n'est pas un flux RSS officiel ni une garantie de disponibilité de la page. Pour ajouter, réglages Coccinelle → Widget Réveil Courrier ou appui long sur l'écran d'accueil. Les tests emploient des fixtures synthétiques sans contacter le site.
