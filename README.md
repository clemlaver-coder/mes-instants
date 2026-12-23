# Mes Instants — APK hors ligne pour MyInstants

Application Android qui synchronise les sons du site **myinstants.com** et les enregistre sur le téléphone. Les sons enregistrés se jouent sans connexion.

Application non officielle, sans lien avec MyInstants.

## Télécharger l'APK

- Page des versions : https://github.com/clemlaver-coder/mes-instants/releases/latest
- Lien direct : https://github.com/clemlaver-coder/mes-instants/releases/download/v1.6/MesInstants-1.6.apk
- Fichier dans le dépôt : [MesInstants-1.6.apk](MesInstants-1.6.apk)

Android 7.0 ou plus récent. Pour installer : ouvrez le fichier sur le téléphone, puis autorisez l'installation depuis cette source si Android le demande.

Si la version 1.1 (avec une autre clé de signature) est déjà installée, désinstallez-la une fois avant d'installer la version 1.6. Ensuite, les mises à jour s'installent par-dessus.

## Fonctions

- **Mes sons** : tableau de boutons brillants comme sur MyInstants. Chaque bouton reprend la couleur réelle du son sur le site. Touchez le bouton ou son titre pour jouer. Filtre local, favori (étoile), suppression (corbeille).
- **Découvrir** : choisir le nombre de sons à télécharger (boutons 50, 100, 200, 500 ou un nombre entré au clavier, de 1 à 1000) puis synchroniser les tendances ou les résultats d'une recherche. Le choix est gardé sur le téléphone.
- **Favoris** : liste des sons marqués d'une étoile.
- **Hors ligne** : chaque son synchronisé est téléchargé en MP3 dans la mémoire de l'application. Il reste jouable sans réseau. La liste et les favoris sont gardés localement.
- **Hors connexion** : la synchronisation est bloquée, un message s'affiche. Les sons déjà enregistrés restent disponibles.
- **Mise à jour automatique** : au démarrage, l'application cherche la dernière version publiée sur GitHub. Elle essaie plusieurs adresses dans l'ordre : l'API GitHub (`releases/latest`), la page des versions de github.com, le flux `releases.atom`, puis le fichier `version.json` du dépôt. Si une adresse est bloquée par le réseau ou limitée par GitHub, les suivantes prennent le relais. Si une version est plus récente, un encart « MISE À JOUR » apparaît dans l'onglet Découvrir, juste sous le bouton « Vérifier ». Le bouton « Mettre à jour » télécharge le nouvel APK depuis la version GitHub (avec plusieurs liens de secours : version GitHub, puis copie de l'APK dans le dépôt), vérifie le fichier, puis lance l'installateur Android. Le bouton « Ouvrir dans le navigateur » télécharge l'APK avec le navigateur du téléphone si l'installation directe est bloquée. Le bouton « Vérifier » de l'onglet Découvrir refait la recherche à la demande. Android demande d'autoriser l'installation depuis cette source au premier essai.

## Comment marche la synchronisation

L'API officielle `myinstants.com/api/v1/instants/` demande maintenant une clé d'authentification (réponse 401). L'application lit donc les pages publiques de myinstants.com (accueil et recherche) et télécharge les fichiers MP3 depuis `www.myinstants.com/media/sounds/`. Elle récupère aussi la couleur de chaque bouton.

Source : `app/java/com/mesinstants/app/MainActivity.java`.

## Structure

- `app/java/.../MainActivity.java` : WebView, pont JavaScript (synchro, téléchargement, lecture audio avec MediaPlayer, suppression, taille du stockage).
- `app/java/.../Updater.java` : vérification et téléchargement des mises à jour depuis GitHub (plusieurs sources), lancement de l'installateur.
- `app/java/.../ApkProvider.java` : fournit l'APK téléchargé à l'installateur Android.
- `app/assets/www/` : interface (HTML, CSS, JS).
- `app/assets/www/img/` : images des boutons brillants (sprite et ombre), téléchargées par le workflow.
- `app/res/` : icônes, thème, textes.
- `build.sh` : construction de l'APK sans Gradle (aapt2, javac, d8, zipalign, apksigner).
- `tools/IconGen.java` : génère les icônes.
- `.github/workflows/build.yml` : construit l'APK sur GitHub et le publie dans la version v1.6.
- `version.json` : numéro de la dernière version, lu par l'application si les autres adresses GitHub échouent.
- `keystore/mesinstants.jks` : clé de signature (mot de passe `mesinstants`). `keystore/mesinstants.jks.b64` est la même clé en texte, utilisée par le workflow GitHub pour signer chaque version avec la même clé : les mises à jour s'installent alors par-dessus l'ancienne version.

## Publier une nouvelle version

1. Changer `android:versionName` (et `android:versionCode`) dans `app/AndroidManifest.xml`.
2. Changer `APK_NAME` dans `build.sh`.
3. Changer le tag et le nom de la version dans `.github/workflows/build.yml` (`tag_name: vX.Y`, `files: MesInstants-X.Y.apk`).
4. Mettre le même numéro dans `version.json` (`{"version":"X.Y"}`).
5. Pousser sur `main`. Le workflow construit l'APK, crée la version GitHub et l'enregistre dans le dépôt. Les téléphones installés voient la mise à jour au prochain lancement.

## Reconstruire l'APK sur son ordinateur

Il faut un JDK 17, Android SDK Platform 34 et Build-Tools 34.0.0.

```bash
java tools/IconGen.java app/res
./build.sh
```

Variables : `JAVA_HOME` (JDK 17) et `ANDROID_SDK` (dossier du SDK Android).
