# KiloWatt

Appli web installable (PWA) de suivi poids et santé : poids, tour de taille, pas, courbes, alertes plateau.

- Hors ligne, aucune inscription, aucune donnée envoyée sur internet : tout reste dans le navigateur de l'appareil.
- Premier lancement : saisir son profil, ou importer un fichier `.json` exporté depuis un autre appareil.
- Installation Android : ouvrir l'adresse dans Chrome, menu ⋮ → « Installer l'application ».

## Publier une mise à jour

1. Modifier les fichiers.
2. Incrémenter `VERSION` dans `sw.js` et `APP_VERSION` dans `index.html`.
3. Pousser sur `main` : GitHub Pages republie, l'appli affiche « Nouvelle version disponible ».
