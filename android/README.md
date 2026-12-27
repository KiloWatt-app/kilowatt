# KiloWatt pour Android

Coquille native autour de l'appli web : elle affiche `https://kilowatt-app.github.io/kilowatt/` et lui donne accès aux pas via Santé Connect (Health Connect). Le code de l'appli reste unique, à la racine du dépôt.

| Changement | À faire |
|---|---|
| `index.html`, `pas.js`, `sw.js`... | Pousser sur `main`. Le téléphone affiche « Nouvelle version disponible ». Pas de nouvel APK. |
| Code dans `android/` | Incrémenter `versionCode` et `versionName` (`app/build.gradle.kts`) et `APK_VERSION` (`pas.js`), compiler, copier l'APK signé dans `telechargement/KiloWatt.apk`, pousser sur `main`. L'appli propose alors le téléchargement. |

## Compiler

JDK 17 ou plus, SDK Android 36.

```
export KILOWATT_SIGNATURE=/chemin/prive/signature.properties
./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

`signature.properties` contient `fichier`, `alias` et `motDePasse`. La clé reste **hors du dépôt**, qui est public. Elle doit être la même à chaque version, sinon Android refuse la mise à jour. `applicationId` ne change jamais, pour la même raison.

## Essayer dans un émulateur

`./gradlew installDebug` installe une appli séparée (`.essai`) qui lit `http://10.0.2.2:8080/`. Servir la racine du dépôt : `python3 -m http.server 8080`.

## Pas

- Samsung Health a un total pour le jour : ce total est pris seul. Sinon, total dédoublonné de Santé Connect, qui inclut le compteur du téléphone sur Android 14 et plus à jour.
- Lecture seule, 30 jours maximum.
- Les jours terminés vont dans l'historique ; une valeur tapée à la main reste prioritaire.
- Widget : pas lus toutes les 30 min environ si la lecture en arrière-plan est autorisée, sinon ceux de la dernière ouverture.

## Synchro NAS

Partage SMB 2/3 signé, chiffré si le NAS le permet, sur le réseau local seulement. Réglages saisis dans l'appli et chiffrés par Android Keystore : rien dans ce dépôt.

- `kilowatt.json` : données ; `sauvegardes/` : une copie par jour, 30 gardées.
- `photos/` : photos avant/après, nommées `date_pose_identifiant.jpg`. Envoyées et reprises à l'ouverture de l'appli seulement. Seule une suppression demandée dans l'appli (`data.photosSupprimees`) efface une photo.
- Fusion à trois dans `synchro.js` (dernier état commun, téléphone, NAS). Champ modifié des deux côtés : le téléphone l'emporte.
- Synchro à l'ouverture, au retour dans l'appli et après chaque saisie. Appli fermée : essai environ toutes les heures en Wi-Fi, au bon vouloir d'Android, et jamais si le NAS a changé entre-temps.
- L'identifiant du NAS est retenu : le mot de passe n'est pas proposé à un autre appareil qui aurait la même adresse.

## Tests

`./gradlew testDebugUnitTest`, avec `KILOWATT_SMB=adresse:port:utilisateur:motdepasse` pour essayer un vrai serveur Samba (voir `NasTest`). `./gradlew connectedDebugAndroidTest` sur émulateur (voir `AppareilTest`).
