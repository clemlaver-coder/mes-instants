# Mes Instants — APK hors ligne pour MyInstants

Application Android qui synchronise les sons du site **myinstants.com** et les enregistre sur le téléphone. Les sons enregistrés se jouent sans connexion.

Application non officielle, sans lien avec MyInstants.

## Télécharger l'APK

- Page des versions : https://github.com/clemlaver-coder/mes-instants/releases/latest
- Lien direct : https://github.com/clemlaver-coder/mes-instants/releases/download/v1.1/MesInstants-1.1.apk
- Fichier dans le dépôt : [MesInstants-1.1.apk](MesInstants-1.1.apk)

Android 7.0 ou plus récent. Pour installer : ouvrez le fichier sur le téléphone, puis autorisez l'installation depuis cette source si Android le demande.

## Fonctions

- **Mes sons** : tableau de boutons brillants comme sur MyInstants. Chaque bouton reprend la couleur réelle du son sur le site. Touchez le bouton ou son titre pour jouer. Filtre local, favori (étoile), suppression (corbeille).
- **Découvrir** : synchroniser les tendances ou les résultats d'une recherche (2 pages, jusqu'à ~72 sons par synchro).
- **Favoris** : liste des sons marqués d'une étoile.
- **Hors ligne** : chaque son synchronisé est téléchargé en MP3 dans la mémoire de l'application. Il reste jouable sans réseau. La liste et les favoris sont gardés localement.
- **Hors connexion** : la synchronisation est bloquée, un message s'affiche. Les sons déjà enregistrés restent disponibles.

## Comment marche la synchronisation

L'API officielle `myinstants.com/api/v1/instants/` demande maintenant une clé d'authentification (réponse 401). L'application lit donc les pages publiques de myinstants.com (accueil et recherche) et télécharge les fichiers MP3 depuis `www.myinstants.com/media/sounds/`. Elle récupère aussi la couleur de chaque bouton.

Source : `app/java/com/mesinstants/app/MainActivity.java`.

## Structure

- `app/java/.../MainActivity.java` : WebView, pont JavaScript (synchro, téléchargement, lecture audio avec MediaPlayer, suppression, taille du stockage).
- `app/assets/www/` : interface (HTML, CSS, JS).
- `app/assets/www/img/` : images des boutons brillants (sprite et ombre), téléchargées par le workflow.
- `app/res/` : icônes, thème, textes.
- `build.sh` : construction de l'APK sans Gradle (aapt2, javac, d8, zipalign, apksigner).
- `tools/IconGen.java` : génère les icônes.
- `.github/workflows/build.yml` : construit l'APK sur GitHub et le publie dans la version v1.1.
- `keystore/mesinstants.jks` : clé de signature locale (mot de passe `mesinstants`).

## Reconstruire l'APK sur son ordinateur

Il faut un JDK 17, Android SDK Platform 34 et Build-Tools 34.0.0.

```bash
java tools/IconGen.java app/res
./build.sh
```

Variables : `JAVA_HOME` (JDK 17) et `ANDROID_SDK` (dossier du SDK Android).
