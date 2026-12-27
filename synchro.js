"use strict";
// Synchro avec le NAS : fusion des données et carte de réglage. Le fichier est lu et écrit par l'appli
// Android (android/.../Nas.kt) ; sans effet dans un navigateur, à part KW_FUSION utilisé par les tests.

// ---------- fusion à trois : base = dernier état commun, local = téléphone, nas = fichier du NAS ----------
// Un champ modifié d'un seul côté est repris. Modifié des deux côtés : le téléphone l'emporte (le NAS garde
// une copie par jour). Un élément supprimé d'un côté mais modifié de l'autre est conservé.
const KW_FUSION = (function () {
  const estObjet = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
  const vide = (v) => v === undefined || v === null || v === "";

  function egal(a, b) {
    if (a === b) return true;
    if (Array.isArray(a) && Array.isArray(b)) return a.length === b.length && a.every((x, i) => egal(x, b[i]));
    if (!estObjet(a) || !estObjet(b)) return false;
    const ka = Object.keys(a).filter((k) => a[k] !== undefined), kb = Object.keys(b).filter((k) => b[k] !== undefined);
    return ka.length === kb.length && ka.every((k) => Object.hasOwn(b, k) && egal(a[k], b[k]));
  }

  // clé d'un élément de tableau : id, sinon date ; null si le tableau n'est pas indexable
  const cle = (x) => estObjet(x) ? (x.id != null ? "i:" + x.id : x.date != null ? "d:" + x.date : null) : null;
  function index(t) {
    const m = new Map();
    for (const x of t) { const c = cle(x); if (c === null || m.has(c)) return null; m.set(c, x); }
    return m;
  }

  function fusion(base, local, nas) {
    if (egal(local, nas)) return local;
    if (base !== undefined) {
      if (egal(base, nas)) return local;
      if (egal(base, local)) return nas;
    }
    if (Array.isArray(local) && Array.isArray(nas)) {
      const l = index(local), n = index(nas), b = (Array.isArray(base) && index(base)) || new Map();
      if (!l || !n) return local.length ? local : nas;
      const res = [];
      for (const c of [...l.keys(), ...[...n.keys()].filter((c) => !l.has(c))]) {
        const v = fusionElement(b.get(c), l.get(c), n.get(c));
        if (v !== undefined) res.push(v);
      }
      return res;
    }
    if (estObjet(local) && estObjet(nas)) {
      const b = estObjet(base) ? base : {}, res = {};
      for (const k of new Set([...Object.keys(local), ...Object.keys(nas)])) {
        const v = fusionElement(b[k], local[k], nas[k]);
        if (v !== undefined) res[k] = v;
      }
      return res;
    }
    // valeur simple changée des deux côtés, ou aucun état commun connu : une case remplie bat une case vide
    if (base === undefined && vide(local)) return nas;
    return local;
  }

  function fusionElement(b, l, n) {
    if (l === undefined && n === undefined) return undefined;
    if (l === undefined) return b !== undefined && egal(b, n) ? undefined : n;   // supprimé ici, inchangé là-bas
    if (n === undefined) return b !== undefined && egal(b, l) ? undefined : l;
    return fusion(b, l, n);
  }

  return { fusion, egal };
})();
if (typeof module !== "undefined") module.exports = KW_FUSION;

(function () {
  if (typeof window === "undefined" || !window.KW_NATIF) return;
  const { appel } = window.KW_NATIF;
  const copie = (o) => JSON.parse(JSON.stringify(o));
  const profilVide = (p) => !(p && p.tailleCm && p.debut && p.poidsDepart && p.objectif);

  let etat = null, enCours = false, encore = false, message = null, minuterie;

  // toute écriture passe par persist() : on garde une copie à envoyer, puis on synchronise
  const persistOrigine = window.persist;
  window.persist = function () {
    const ok = persistOrigine();
    if (ok && etat && etat.configure) { clearTimeout(minuterie); minuterie = setTimeout(envoyer, 4000); }
    return ok;
  };
  async function envoyer() {
    clearTimeout(minuterie); minuterie = null;
    await appel("nasAttente", { contenu: JSON.stringify(data) });
    synchroniser(false);
  }

  function appliquer(fusionnees) {
    const profilChange = !KW_FUSION.egal(fusionnees.profil, data.profil);
    data = fusionnees;
    normalize();
    if (!persistOrigine()) throw new Error("mémoire du téléphone pleine");
    render();
    if (profilChange) fillProfile();
    window.KW_NATIF.quandPas?.();
  }

  async function unPassage() {
    const r = await appel("nasLire");
    if (!r.ok) return r;
    let aEcrire;
    if (r.contenu == null) aEcrire = JSON.stringify(data);
    else {
      let nas;
      try { nas = JSON.parse(r.contenu); } catch (e) { nas = null; }
      if (!nas || !nas.profil || !Array.isArray(nas.entrees))
        return { ok: false, erreur: "Le fichier kilowatt.json du NAS est illisible. Rien n'a été modifié : reprends une copie du dossier « sauvegardes »." };
      if ((nas.version || 1) > (data.version || 1))
        return { ok: false, erreur: "Les données du NAS viennent d'une version plus récente : mets d'abord KiloWatt à jour." };
      // appli vide (réinstallation, téléphone neuf) : l'absence de saisies n'est pas une suppression
      const neuf = !data.entrees.length && profilVide(data.profil);
      const base = r.base && !neuf ? JSON.parse(r.base) : undefined;
      const local = copie(data);
      if (neuf && !profilVide(nas.profil)) local.profil = nas.profil;
      const res = KW_FUSION.fusion(base, local, nas);
      if (!KW_FUSION.egal(res, data)) appliquer(res);
      aEcrire = KW_FUSION.egal(data, nas) ? r.contenu : JSON.stringify(data);
    }
    return appel("nasEcrire", { contenu: aEcrire, empreinte: r.empreinte ?? null, jour: iso() });
  }

  async function synchroniser(demande) {
    if (enCours) { encore = true; return; }
    enCours = true; message = null;
    if (demande) afficher();
    try {
      let r = await unPassage();
      for (let i = 0; i < 2 && !r.ok && r.conflit; i++) r = await unPassage();
      if (!r.ok && !r.injoignable) message = r.erreur;
      else if (demande) toast(r.ok ? "Synchro faite ✓" : r.erreur, r.ok);
    } catch (e) { message = "Synchro interrompue : " + e.message; }
    enCours = false;
    await lireEtat();
    if (encore) { encore = false; synchroniser(false); }
    else synchroniserPhotos(); // après les données : les suppressions faites ailleurs sont alors connues
  }

  // ---------- photos avant/après ----------
  // Une photo ne change jamais : on envoie celles qui manquent au NAS, on reprend celles qui manquent ici.
  // Seule une suppression demandée par l'utilisateur (data.photosSupprimees) efface, jamais une simple absence.
  const photosPrises = () => etat && etat.ok && etat.configure && window.KW_NATIF.version() >= 3;
  let photosEnCours = false, photosEncore = false;
  const { ajouter: ajouterPhoto, supprimer: supprimerPhoto } = KW_PHOTOS;
  KW_PHOTOS.ajouter = async (p) => { const r = await ajouterPhoto(p); synchroniserPhotos(); return r; };
  KW_PHOTOS.supprimer = async (id) => {
    const r = await supprimerPhoto(id);
    if (!Array.isArray(data.photosSupprimees)) data.photosSupprimees = [];
    if (!data.photosSupprimees.some((s) => s.id === id)) data.photosSupprimees.push({ id });
    window.persist(); synchroniserPhotos();
    return r;
  };

  const nomPhoto = (p) => `${p.date}_${String(p.pose || "").replace(/[^\p{L}\p{N} -]/gu, "").slice(0, 40)}_${p.id}.jpg`;
  const lireNom = (nom) => { const m = /^(\d{4}-\d{2}-\d{2})_([^_]*)_(.+)\.jpg$/.exec(nom); return m && { nom, date: m[1], pose: m[2], id: m[3] }; };
  const enBase64 = (blob) => new Promise((ok, ko) => {
    const l = new FileReader();
    l.onload = () => ok(l.result.slice(l.result.indexOf(",") + 1)); l.onerror = () => ko(l.error);
    l.readAsDataURL(blob);
  });
  async function depuisBase64(texte) {
    const blob = new Blob([Uint8Array.from(atob(texte), (c) => c.charCodeAt(0))], { type: "image/jpeg" });
    const img = await createImageBitmap(blob); // refuse un fichier abîmé
    return { blob, w: img.width, h: img.height };
  }
  const infoPhotos = (texte) => { const p = document.querySelector("#photosCopie"); if (p) p.textContent = texte; };

  async function synchroniserPhotos() {
    if (!photosPrises()) return;
    if (photosEnCours) { photosEncore = true; return; }
    photosEnCours = true;
    const faire = async (action, params) => {
      const r = await appel(action, params);
      if (!r.ok) throw Object.assign(new Error(r.erreur), { injoignable: r.injoignable });
      return r;
    };
    let recues = 0, abimees = 0;
    try {
      const nas = (await faire("nasPhotos")).noms.map(lireNom).filter(Boolean);
      const effacees = new Set((data.photosSupprimees || []).map((s) => s.id));
      const ici = await KW_PHOTOS.tout(), idsIci = new Set(ici.map((p) => p.id)), idsNas = new Set(nas.map((p) => p.id));
      for (const p of nas) {
        if (effacees.has(p.id)) await faire("nasPhotoSupprimer", { nom: p.nom });
        else if (!idsIci.has(p.id)) {
          const { contenu } = await faire("nasPhotoLire", { nom: p.nom });
          try { await ajouterPhoto({ id: p.id, date: p.date, pose: p.pose, type: "image/jpeg", ...(await depuisBase64(contenu)) }); recues++; }
          catch (e) { abimees++; }
        }
      }
      for (const p of ici) {
        if (effacees.has(p.id)) { await supprimerPhoto(p.id); recues++; }
        else if (!idsNas.has(p.id)) await faire("nasPhotoEcrire", { nom: nomPhoto(p), contenu: await enBase64(p.blob) });
      }
      const n = (await KW_PHOTOS.tout()).length;
      infoPhotos((n ? `Copie sur ton NAS à jour : ${n} photo${n > 1 ? "s" : ""}.` : "Tes photos seront copiées sur ton NAS, chez toi en Wi-Fi.")
        + (abimees ? ` ${abimees} fichier(s) illisible(s) sur le NAS.` : ""));
    } catch (e) {
      infoPhotos(e.injoignable ? "Copie sur ton NAS en attente : elle se fait à l'ouverture de l'appli, chez toi en Wi-Fi."
        : "Copie des photos sur le NAS interrompue : " + e.message);
    }
    photosEnCours = false;
    if (recues) renderPhotos();
    if (photosEncore) { photosEncore = false; synchroniserPhotos(); }
  }

  // ---------- carte de l'onglet Profil ----------
  const carte = window.KW_NATIF.carte("nasCard");
  async function lireEtat() { etat = await appel("nasEtat"); afficher(); }
  const quand = (t) => new Date(t).toLocaleString("fr-FR", { weekday: "short", day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });

  function afficher() {
    const { titre, ligne, bouton, rangee } = window.KW_NATIF;
    if (!etat || !etat.ok) return;
    const c = [titre("Synchro NAS")];
    if (!etat.configure) {
      c.push(ligne("Copie tes données sur ton NAS et tes photos quand tu es chez toi en Wi-Fi. Rien ne passe par internet."));
      c.push(rangee(bouton("Régler le NAS", () => appel("nasReglages"))));
    } else {
      c.push(ligne(enCours ? "Synchro en cours…" : etat.dernier ? "Dernière synchro : " + quand(etat.dernier) + "." : "Pas encore synchronisé."));
      if (message) c.push(ligne(message, "alert warn"));
      else if (etat.attente && !enCours) c.push(ligne("Des saisies attendent d'être envoyées. L'envoi se fait à l'ouverture de l'appli, chez toi en Wi-Fi.", "muted"));
      const b = bouton("Synchroniser", () => synchroniser(true)); b.disabled = enCours;
      c.push(rangee(b, bouton("Réglages du NAS", () => appel("nasReglages"), true)));
    }
    carte.replaceChildren(...c);
    carte.hidden = false;
  }

  document.addEventListener("visibilitychange", async () => {
    if (document.hidden) { if (minuterie) envoyer(); return; }
    await lireEtat();
    if (etat.configure) synchroniser(false);
  });
  lireEtat().then(() => { if (etat.configure) synchroniser(false); });
})();
