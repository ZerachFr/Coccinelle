# Prototype de partage vers YouTube Music (non déployé)

Depuis **Partager → Coccinelle**, partager le texte ou l’URL d’un seul morceau. Ni flux audio, ni PDF, ni fichier ne sont lus. Une URL YouTube exacte donne un identifiant vidéo vérifié via l’API officielle, puis une seule action « Ajouter à la playlist ». Un lien Shazam n’est jamais ouvert : les métadonnées présentes dans le texte sont reprises, ou le titre indiqué par l’URL sert seulement d’indice éditable. Le titre et l’artiste corrigés sont envoyés à YouTube uniquement après « Chercher sur YouTube » ; une sélection explicite est requise. L’API est celle de YouTube Data, pas le moteur privé de recherche YouTube Music : certains résultats ou éditions peuvent manquer. Aucun téléchargement, scraping ou synchro automatique de Shazam.

## Configure une playlist de test et OAuth

Le prototype reste désactivé pour les appels réels tant que le build Gradle n’a pas reçu `-PMUSIC_SHARE_OAUTH_ENABLED=true`. Le parcours factice permet de tester sans compte ni API.

1. Dans YouTube Music, créer personnellement une **nouvelle playlist privée de test** (playlist classique avec identifiant PL…), pas la vraie playlist semestre. Copier son lien.
2. Dans Google Cloud Console, créer un projet personnel dédié, activer **YouTube Data API v3**. Ne pas engager d’employeur ni utiliser de projet professionnel. Consulter Google Auth Platform. Pour une application personnelle réservée au propriétaire du projet, Google propose le mode Personal (choix irréversible ; vérifier que le propriétaire est bien le compte personnel prévu). Alternative : mode External / Testing avec le compte ajouté aux testeurs ; les autorisations peuvent expirer.
3. Déclarer un client OAuth **Android** pour le package exact `fr.deckandroid.app` et le **SHA-1 du certificat qui signe l’APK réellement installé**. Le vérifier localement avec `apksigner verify --print-certs /chemin/app.apk`. Pour une APK debug de test, son SHA-1 diffère généralement de celui de l’APK de production : créer un client distinct. Ne jamais transmettre clé privée, mot de passe, token ou secret par chat, ni déposer ces données dans Git.
4. Le client Android n’a pas besoin d’un secret dans le code. Construire une APK debug jetable avec `gradle :app:assembleDebug -PMUSIC_SHARE_OAUTH_ENABLED=true`. Ne pas remplacer l’installation de production par une APK debug signée autrement ; utiliser un appareil de test ou émulateur avec Google Play Services. À terme, recompiler la release avec la signature et version du projet existant (hors de ce prototype).
5. Bibliothèque musicale → Playlist des découvertes → coller le lien de test (ou choisir un raccourci de bibliothèque), « Vérifier cette playlist » puis accepter, personnellement, l’écran de consentement Google. Choisir la chaîne YouTube propriétaire. Vérifier le nom et la visibilité affichés et confirmer « Choisir cette playlist ». Si l’accès est refusé ou la chaîne n’est pas la bonne, aucun ajout.

**Attention :** la portée OAuth officielle `https://www.googleapis.com/auth/youtube` autorise la gestion du compte YouTube ; elle est plus large que l’unique playlist ciblée. YouTube ne propose pas de portée limitée à une playlist. Coccinelle n'utilise la portée que pour les lectures nécessaires et l'insertion confirmée dans la liste choisie, sans suppression ni modification d’autres playlists. Le token reste en mémoire ; aucun token de renouvellement, clé ou donnée Google dans le stockage. L’identifiant choisi par l’utilisateur (et lui seul) est stocké localement hors sauvegarde ; titre, candidat, chaîne et visibilité API ne sont pas persistés. « Déconnecter Google et effacer le choix » révoque l’accès et efface le choix ; il reste possible de révoquer via https://myaccount.google.com/permissions.

## Validation réelle, uniquement après consentement

- Partager un morceau exact de YT Music vers Coccinelle. Contrôler le titre, la chaîne et la destination. Fermer sans ajouter, puis relancer et confirmer. La playlist de test doit contenir exactement le morceau demandé. Repartager le même morceau : « déjà présent » et aucun doublon.
- Partager en français depuis Shazam : vérifier ce que l'application transmet réellement ; corriger le titre/artiste au besoin. Contrôler les candidats, sélectionner celui voulu, puis confirmer. Les éditions live/remix/album distinctes peuvent correspondre à des identifiants vidéo différents ; le dédoublonnage est par identifiant exact.
- Changer de playlist dans les réglages, tester une playlist non détenue, annuler OAuth, retirer l'autorisation, couper le réseau. Ne jamais réessayer automatiquement une écriture dont le résultat est incertain. Vérifier la playlist manuellement. Le verrou anti-doublon sérialise les insertions sur ce téléphone ; il n'est pas transactionnel entre appareils.

Tests automatisés : parseur, choix, droits, changement de destination, anti-doublon, erreurs et Intent ACTION_SEND sur émulateur avec fausse API. Aucun compte réel, consentement Google, playlist réelle ni catalogue Shazam réel n'est utilisé par ces tests.

Documentation officielle :
- https://developer.android.com/identity/authorization
- https://developers.google.com/youtube/data/guides/authentication
- https://developers.google.com/youtube/v3/docs/playlistItems/insert
- https://developers.google.com/youtube/v3/docs/playlistItems/list
- https://developers.google.com/youtube/terms/developer-policies
- https://support.google.com/cloud/answer/15549945
- https://support.apple.com/guide/shazam/deva91f77c6a/web
