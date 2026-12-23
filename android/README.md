# KiloWatt pour Android

Coquille native autour de l'appli web : elle affiche `https://kilowatt-app.github.io/kilowatt/` et lui donne accès aux pas via Santé Connect (Health Connect). Le code de l'appli reste unique, à la racine du dépôt.

| Changement | À faire |
|---|---|
| `index.html`, `pas.js`, `sw.js`... | Pousser sur `main`. Le téléphone affiche « Nouvelle version disponible ». Pas de nouvel APK. |
| Code dans `android/` | Incrémenter `versionCode` et `versionName` (`app/build.gradle.kts`) et `APK_VERSION` (`pas.js`), compiler, publier l'APK dans une release GitHub. L'appli propose alors le téléchargement. |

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
- Lecture seule, 30 jours maximum, uniquement quand l'appli est ouverte.
- Les jours terminés vont dans l'historique ; une valeur tapée à la main reste prioritaire.
