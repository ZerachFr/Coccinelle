# Notes d'architecture Deck 0.2

- Interface : Jetpack Compose, `HorizontalPager` pour Musique / Navigation, grilles 2×4, éditeurs modaux.
- Widgets : Jetpack Glance, deux `GlanceAppWidget` distincts (Musique / Navigation). Les widgets utilisent une présentation textuelle compacte pour rester dans les contraintes RemoteViews ; les images plein cadre sont affichées dans l'application.
- Modèle musique : `Playlist` (identité, lien YouTube, nom, image, historique) séparé de `MusicSlot` (index + playlistId).
- Modèle GPS : `Destination` (identité, nom, app, adresse, lien ABRP, image) séparé de `NavSlot` (index + destinationId). Adresse et URL ABRP ne s'écrasent jamais mutuellement.
- Persistance : SharedPreferences JSON, simple et locale. Les images carrées JPEG 512×512 sont stockées dans `filesDir/covers`; les chemins sont conservés dans les modèles. Les bibliothèques démarrent vides : aucune donnée personnelle n’est intégrée au dépôt.
- Maps : URL officielle de directions avec destination encodée.
- Waze : URL `https://waze.com/ul?q=...&navigate=yes`.
- ABRP : seule une URL HTTPS fournie par l'utilisateur et dont l'hôte est `abetterrouteplanner.com` ou un sous-domaine est ouverte. Aucun format de lien n'est inventé.
- Sécurité : aucune permission réseau ou localisation demandée ; les liens sont remis aux applications externes via ACTION_VIEW.
