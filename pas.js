"use strict";
// Compteur de pas et fonctions propres à l'appli Android (dossier android/).
// Sans effet dans un navigateur : window.KiloWattNatif n'existe que dans l'appli.
// Utilise les fonctions globales de index.html (data, persist, render, toast...).
(function () {
  const pont = window.KiloWattNatif;
  if (!pont) return;

  // dernière version de l'appli Android publiée : à incrémenter avec versionCode (android/app/build.gradle.kts)
  const APK_VERSION = 3;
  const APK_ADRESSE = "https://github.com/KiloWatt-app/kilowatt/raw/main/telechargement/KiloWatt.apk";

  // --- échanges avec l'appli ---
  const attente = new Map();
  let numero = 0;
  pont.onmessage = (ev) => {
    const r = JSON.parse(ev.data), fin = attente.get(r.id);
    attente.delete(r.id);
    if (fin) fin(r);
  };
  const appel = (action, params = {}) => new Promise((ok) => {
    const id = ++numero;
    attente.set(id, ok);
    pont.postMessage(JSON.stringify({ id, action, ...params }));
  });

  // l'appli est déjà installée : pas de bandeau d'installation
  document.querySelector("#installBar")?.remove();

  // export : le téléchargement du navigateur n'existe pas ici, l'appli ouvre « Enregistrer sous »
  document.querySelector("#btnExport").addEventListener("click", async (ev) => {
    ev.stopImmediatePropagation();
    ev.preventDefault();
    const r = await appel("exporter", { nom: "suivi-poids-" + iso() + ".json", contenu: JSON.stringify(data, null, 2) });
    if (r.ok) toast("Fichier enregistré ✓");
    else if (r.erreur !== "annule") toast("Export impossible : " + r.erreur, false);
  }, true);

  // --- pas ---
  const carte = document.querySelector("#pasCard");
  let etat = null, jours = [], erreur = null, luA = null, enCours = false;

  // Reporte les jours terminés dans les saisies. Une valeur tapée à la main reste prioritaire :
  // pasAuto garde la dernière valeur écrite ici, une valeur différente vient donc de l'utilisateur.
  function reporter() {
    if (!profilOk()) return;
    const aujourdhui = iso();
    let change = false;
    for (const j of jours) {
      if (j.date >= aujourdhui || j.date < data.profil.debut) continue;
      const e = entree(j.date);
      if (e.pas != null && e.pas !== e.pasAuto) continue;
      if (e.pas === j.pas) continue;
      e.pas = e.pasAuto = j.pas;
      change = true;
    }
    if (change && persist()) render();
  }

  async function actualiser() {
    if (enCours) return;
    enCours = true;
    try {
      etat = await appel("etat");
      erreur = etat.ok ? null : etat.erreur;
      if (etat.autorise) {
        const r = await appel("pas", { jours: 30 });
        if (r.ok) { jours = r.jours; luA = new Date(); reporter(); window.KW_NATIF.quandPas?.(); }
        else erreur = r.erreur;
      }
    } finally { enCours = false; }
    afficher();
  }

  function bouton(texte, action, secondaire) {
    const b = document.createElement("button");
    b.type = "button"; b.textContent = texte; b.onclick = action;
    if (secondaire) b.className = "ghost";
    return b;
  }
  function ligne(texte, classe) {
    const p = document.createElement("p");
    p.textContent = texte; p.className = classe || ""; p.style.margin = "0 0 10px";
    return p;
  }
  const reglages = async () => {
    const r = await appel("reglages");
    if (!r.ok) toast("Ouvre Paramètres, puis cherche « Santé Connect ».", false);
  };
  async function activer() {
    const r = await appel("autoriser");
    if (r.ok && r.autorise) { toast("Compteur de pas activé ✓"); actualiser(); return; }
    // après deux refus, Android n'affiche plus la demande : il faut passer par les réglages
    erreur = r.ok ? "Accès aux pas non accordé. Si la demande ne s'affiche plus, autorise KiloWatt dans Santé Connect." : r.erreur;
    afficher();
  }

  function afficher() {
    if (!carte || !etat) return;
    const titre = document.createElement("h2"); titre.textContent = "Pas du jour";
    const actions = document.createElement("div");
    actions.style.cssText = "display:flex;flex-wrap:wrap;gap:8px;margin-top:12px";
    const contenu = [titre];

    if (erreur) contenu.push(ligne(erreur, "alert warn"));
    if (etat.ok && !etat.disponible) {
      contenu.push(ligne(etat.aInstaller
        ? "Il manque Santé Connect (Google) sur ce téléphone, ou il est à mettre à jour."
        : "Santé Connect n'est pas disponible sur ce téléphone : saisis tes pas à la main."));
      if (etat.aInstaller) actions.append(bouton("Installer Santé Connect", reglages));
    } else if (etat.ok && !etat.autorise) {
      contenu.push(ligne("KiloWatt peut lire tes pas dans Santé Connect, où Samsung Health les envoie. Ils restent sur ce téléphone."));
      actions.append(bouton("Activer le compteur", activer));
      if (erreur) actions.append(bouton("Ouvrir Santé Connect", reglages, true));
    } else if (etat.ok) {
      const j = jours.find((x) => x.date === iso());
      const n = j ? j.pas : 0, cible = profilOk() ? pasCible(weekNo(iso())) : null;
      const v = ligne(n.toLocaleString("fr-FR") + (cible ? " / " + cible.toLocaleString("fr-FR") : "") + " pas");
      v.style.cssText = "font-size:28px;font-weight:650;margin:0 0 8px";
      contenu.push(v);
      if (cible) {
        const barre = document.createElement("progress");
        barre.max = cible; barre.value = Math.min(n, cible);
        barre.style.cssText = "width:100%;height:12px;accent-color:var(--ok)";
        barre.setAttribute("aria-label", "Avancement de l'objectif de pas");
        contenu.push(barre);
      }
      if (j) contenu.push(ligne("Source : " + j.source + ", lu à " + luA.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" }) + ". Les jours terminés s'ajoutent seuls à l'historique.", "muted"));
      if (!jours.some((x) => x.source === "Samsung Health") && etat.samsungHealth) {
        contenu.push(ligne("Samsung Health n'envoie pas encore ses pas. Dans Samsung Health : ⋮, Paramètres, Santé Connect, puis autorise les pas.", "alert info"));
        actions.append(bouton("Ouvrir Samsung Health", () => appel("samsung"), true));
      } else if (!j) contenu.push(ligne("Aucun pas reçu aujourd'hui pour l'instant.", "muted"));
      actions.append(bouton("Actualiser", actualiser, true));
    }
    if (etat.ok && etat.version < APK_VERSION) {
      const a = ligne("Nouvelle version de l'appli Android disponible. Installe-la par-dessus, tes saisies sont conservées. ", "alert info");
      const l = document.createElement("a"); l.href = APK_ADRESSE; l.textContent = "Télécharger";
      a.append(l); contenu.push(a);
    }
    if (actions.childElementCount) contenu.push(actions);
    carte.replaceChildren(...contenu);
    // pas de profil : la carte reste masquée avec le reste de l'appli
    carte.hidden = !profilOk();
  }

  // ---------- partagé avec synchro.js et telephone.js ----------
  window.KW_NATIF = {
    appel, bouton, ligne,
    titre(texte) { const h = document.createElement("h2"); h.textContent = texte; return h; },
    rangee(...elements) {
      const d = document.createElement("div");
      d.style.cssText = "display:flex;flex-wrap:wrap;gap:8px;margin-top:12px"; d.append(...elements);
      return d;
    },
    // nouvelle carte en bas de l'onglet Profil, masquée tant qu'elle est vide
    carte(id) {
      const s = document.createElement("section");
      s.id = id; s.className = "card"; s.hidden = true;
      document.querySelector('.tab[data-tab="profil"]').append(s);
      return s;
    },
    version: () => etat?.version ?? 0,
    pasDuJour: () => jours.find((x) => x.date === iso())?.pas ?? null,
    quandPas: null
  };

  document.addEventListener("visibilitychange", () => { if (!document.hidden) actualiser(); });
  // profil saisi ou importé : la carte apparaît et les pas du mois sont repris
  for (const id of ["#formProfile", "#fileImport"])
    document.querySelector(id)?.addEventListener("change", () => setTimeout(actualiser, 500));
  actualiser();
})();
