# Mises à jour Android et signature permanente

Android conserve les données privées et les widgets quand un APK de même identifiant est installé **par-dessus** l’application existante. Il impose un certificat de signature compatible et refuse normalement un numéro de version inférieur. Des APK debug compilés sur des runners GitHub fraîchement provisionnés n'ont pas la même clé. Deux artefacts historiques Coccinelle vérifiés avaient tous les deux le `versionCode` 2 mais des certificats distincts.

## Une seule configuration, à conserver

Si une clé permanente Coccinelle existe déjà, retrouver son fichier et ses mots de passe et **réutiliser cette même clé**. Ne pas la remplacer. Si aucune clé n'existe, créer un keystore sur son propre ordinateur avec `keytool` (fourni avec un JDK) :

```powershell
keytool -genkeypair -v -keystore "$HOME/coccinelle-release.jks" -storetype PKCS12 -alias coccinelle -keyalg RSA -keysize 3072 -validity 10000
```

La commande demande un mot de passe, à conserver dans un gestionnaire de mots de passe. PKCS12 utilise généralement le même mot de passe pour le keystore et la clé. Stocker le fichier **hors du dépôt**, avec une deuxième copie chiffrée hors de l'appareil. Ne jamais le joindre à un chat, à un ticket, ni le publier dans GitHub en clair. La clé privée ne peut pas être reconstruite à partir d'un APK et son absence bloquerait les futures mises à jour signées.

Afficher le certificat public (pas la clé privée) :

```powershell
keytool -list -v -keystore "$HOME/coccinelle-release.jks" -alias coccinelle
```

Noter l'empreinte **SHA256** du certificat.

## Configurer GitHub (une fois)

Dans `ZerachFr/Coccinelle`, Settings → Environments, créer l’environnement `coccinelle-signing`. Restreindre les branches aux branches de travail autorisées (`integration/reconcile-coccinelle`) et `main` si nécessaire ; ajouter une approbation manuelle si souhaité. Dans cet environnement, créer :

- **Secret** `ANDROID_KEYSTORE_BASE64` : le contenu du fichier keystore encodé en Base64 (pas son chemin).
- **Secret** `ANDROID_KEYSTORE_PASSWORD` : mot de passe du keystore.
- **Secret** `ANDROID_KEY_ALIAS` : nom de la clé (`coccinelle` si créée comme ci-dessus, sinon l'alias existant).
- **Secret** `ANDROID_KEY_PASSWORD` : mot de passe de la clé.
- **Variable** `ANDROID_SIGNING_CERT_SHA256` : empreinte publique SHA-256 (avec ou sans les deux-points).

Pour le secret Base64, avec GitHub CLI déjà authentifié, on peut transmettre le fichier sans l’afficher ni conserver le Base64 dans un fichier. PowerShell :

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME/coccinelle-release.jks")) | gh secret set ANDROID_KEYSTORE_BASE64 --env coccinelle-signing --repo ZerachFr/Coccinelle
```

Linux/macOS (Bash) :

```bash
base64 < "$HOME/coccinelle-release.jks" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --env coccinelle-signing --repo ZerachFr/Coccinelle
```

Les mots de passe et l’alias peuvent être renseignés directement dans GitHub Settings (ou via `gh secret set NOM --env coccinelle-signing --repo ZerachFr/Coccinelle`, qui demande la valeur). L’empreinte publique est une *variable*, pas un secret. Ne jamais envoyer les secrets à l'assistant. Les secrets ne sont pas nécessaires aux tests debug.

## Installer et mettre à jour

1. Depuis le téléphone, exporter la sauvegarde Coccinelle (ZIP ou ancienne JSON) et vérifier que le fichier est présent, non vide et copié en dehors de l'application. Garder la copie à un autre endroit sûr. Capturer l'écran d'accueil et noter les widgets/taille si l'installation actuelle utilise une clé debug différente.
2. GitHub → Actions → **Build Coccinelle APK** → Run workflow → choisir `integration/reconcile-coccinelle` pour tester cette proposition (ou `main` une fois l'intégration autorisée). Le déclenchement manuel demande la compilation signée. Si une protection d'environnement le demande, approuver cette exécution spécifique.
3. Télécharger `Coccinelle-installable-N`. Le build utilise la même clé permanente et `N = github.run_number` du workflow historique unique, qui avance pour chaque *nouvelle* exécution même sur une autre branche. Relancer un même run ne crée pas une nouvelle version ; utiliser un nouveau Run workflow pour avancer. `apksigner` et `aapt` vérifient signature/certificat épinglé, identifiant et versionCode avant l'upload. Aucune GitHub Release n'est créée.
4. **D'abord essayer d'installer par-dessus l'application présente** (`Mettre à jour`). Si elle possède déjà la clé permanente, aucune désinstallation n’est nécessaire. Si Android refuse à cause d'un ancien certificat debug, la migration d'une clé debug privée indisponible vers la clé permanente exige une désinstallation unique. Ne pas désinstaller tant que l'APK stable est prêt, sa signature vérifiée et la sauvegarde contrôlée et copiée. Réimporter ensuite les données et recréer les widgets une dernière fois. Le système Android ne permet pas à Coccinelle de sauvegarder/restaurer les placements exacts des widgets de son lanceur.
5. Toutes les mises à jour suivantes emploient uniquement les artefacts `Coccinelle-installable-N`, sans désinstallation. Les APK `debug-EPHEMERE` ne servent qu’aux essais CI ; ils ne sont pas compatibles avec les APK stables.

Un certificat différent ou un numéro de version différent de celui attendu fait échouer le contrôle avant mise à disposition. En cas de problème, ne pas désinstaller : vérifier le certificat et la version de l'APK produit, puis corriger la configuration de signature.
