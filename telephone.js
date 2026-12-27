"use strict";
// Rappels, widget et dictée de l'appli Android. Sans effet dans un navigateur.
(function () {
  if (!window.KW_NATIF) return;
  const { appel, titre, ligne, bouton, rangee } = window.KW_NATIF;

  // ---------- résumé du jour, lu par le widget et par les rappels ----------
  function resume() {
    if (!profilOk()) return null;
    const auj = iso(), e = entree(auj, false), t = totalJour(e);
    const pesees = data.entrees.filter((x) => x.poids != null).sort((a, b) => a.date.localeCompare(b.date));
    const derniere = pesees[pesees.length - 1];
    return {
      date: auj, poids: derniere?.poids ?? null, poidsDate: derniere?.date ?? null,
      pas: window.KW_NATIF.pasDuJour() ?? e?.pas ?? null, pasCible: pasCible(weekNo(auj)),
      kcal: t?.kcal ?? 0, kcalCible: +data.profil.kcalCible || null, repas: repasDu(e).length
    };
  }
  let dernier = "";
  function envoyer() {
    const r = resume(), texte = JSON.stringify(r);
    if (!r || texte === dernier) return;
    dernier = texte;
    appel("resume", { resume: r });
  }
  const persistPrecedent = window.persist;
  window.persist = function () { const ok = persistPrecedent(); setTimeout(envoyer, 0); return ok; };
  window.KW_NATIF.quandPas = envoyer;

  // ---------- carte « Rappels et widget » ----------
  const carte = window.KW_NATIF.carte("telCard");
  let etat = null;

  function reglage(texte, r, change) {
    const l = document.createElement("label"), c = document.createElement("input"), h = document.createElement("input");
    l.style.cssText = "display:flex;align-items:center;gap:10px;margin:8px 0";
    c.type = "checkbox"; c.checked = r.actif; c.style.cssText = "width:22px;height:22px;flex:none";
    h.type = "time"; h.value = r.heure; h.style.cssText = "width:auto;margin-left:auto"; h.setAttribute("aria-label", "Heure : " + texte);
    const maj = () => { if (h.value) change({ actif: c.checked, heure: h.value }); };
    c.onchange = maj; h.onchange = maj;
    l.append(c, texte, h);
    return l;
  }
  async function regler(nom, valeur) {
    const r = await appel("rappels", { ...etat.rappels, [nom]: valeur });
    if (!r.ok) { toast("Rappel non enregistré : " + r.erreur, false); return lire(); }
    if (valeur.actif && !r.notifications) toast("Notifications refusées : autorise-les dans les réglages Android de KiloWatt.", false);
    else toast("Rappels enregistrés ✓");
    lire();
  }
  async function lire() {
    etat = await appel("telephone");
    if (!etat.ok) return;
    const c = [titre("Rappels et widget"),
      reglage("Pesée, lundi et jeudi", etat.rappels.pesee, (v) => regler("pesee", v)),
      reglage("Repas, si rien n'est noté", etat.rappels.repas, (v) => regler("repas", v))];
    if ((etat.rappels.pesee.actif || etat.rappels.repas.actif) && !etat.notifications)
      c.push(ligne("Les notifications de KiloWatt sont coupées sur ce téléphone.", "alert warn"));
    c.push(ligne("Android peut décaler un rappel de quelques minutes pour économiser la batterie.", "muted"));
    const b = [];
    if (etat.widget) b.push(bouton("Ajouter le widget", async () => {
      const r = await appel("widget");
      if (!r.ok) toast("Appui long sur l'écran d'accueil, puis Widgets, puis KiloWatt.", false);
    }, true));
    if (etat.pasFond === "a_demander") b.push(bouton("Pas du widget à jour en continu", async () => {
      const r = await appel("pasFond");
      toast(r.accorde ? "Pas lus aussi appli fermée ✓" : "Non accordé : le widget garde les pas de la dernière ouverture.", !!r.accorde);
      lire();
    }, true));
    if (b.length) c.push(rangee(...b));
    carte.replaceChildren(...c);
    carte.hidden = false;
    dictee();
  }

  // ---------- téléchargements et impression, absents d'une WebView ----------
  const enBase64 = async (blob) => {
    const o = new Uint8Array(await blob.arrayBuffer()); let s = "";
    for (let i = 0; i < o.length; i += 32768) s += String.fromCharCode(...o.subarray(i, i + 32768));
    return btoa(s);
  };
  const ancienApk = () => {
    if (window.KW_NATIF.version() >= 3) return false;
    toast("Installe d'abord la nouvelle version de l'appli Android (onglet Accueil).", false);
    return true;
  };
  document.addEventListener("click", (ev) => {
    const a = ev.target.closest?.("a[download]");
    if (!a || !a.href.startsWith("blob:")) return;
    ev.preventDefault();
    const nom = a.download, lecture = fetch(a.href); // lancé tout de suite : l'adresse peut être révoquée juste après
    lecture.then((r) => r.blob()).then(async (b) => {
      if (ancienApk()) return;
      const r = await appel("exporter", { nom, base64: await enBase64(b) });
      if (r.ok) toast("Fichier enregistré ✓"); else if (r.erreur !== "annule") toast("Enregistrement impossible : " + r.erreur, false);
    });
  }, true);
  document.querySelector("#btnPhotosDl")?.addEventListener("click", async (ev) => {
    ev.stopImmediatePropagation();
    const l = await KW_PHOTOS.tout();
    if (!l.length) { toast("Aucune photo.", false); return; }
    if (ancienApk()) return;
    let r = await appel("choisirDossier"), n = 0;
    if (!r.ok) return;
    for (const p of l) {
      r = await appel("enregistrerDans", { nom: `kilowatt-${p.date}-${p.pose.toLowerCase()}.jpg`, type: "image/jpeg", base64: await enBase64(p.blob) });
      if (!r.ok) { toast(`Arrêt après ${n} photo(s) : ${r.erreur}`, false); return; }
      n++;
    }
    toast(n + " photo(s) enregistrée(s) ✓");
  }, true);
  window.print = async () => { if (!ancienApk()) await appel("imprimer", { titre: "Bilan KiloWatt" }); };

  // ---------- dictée du repas ----------
  function dictee() {
    const zone = document.querySelector('#formRepas textarea[name="texte"]');
    if (!etat.dictee || !zone || document.querySelector("#btnDicter")) return;
    const b = bouton("🎤 Dicter", async () => {
      const r = await appel("dicter");
      if (!r.ok) { if (r.erreur !== "annule") toast("Dictée impossible : " + r.erreur, false); return; }
      zone.value = (zone.value.trim() ? zone.value.trim() + ", " : "") + r.texte;
      zone.dispatchEvent(new Event("input", { bubbles: true }));
    }, true);
    b.id = "btnDicter"; b.style.marginTop = "6px"; b.style.alignSelf = "flex-start";
    (zone.closest("label") || zone).after(b);
  }

  document.addEventListener("visibilitychange", () => { if (!document.hidden) { lire(); envoyer(); } });
  lire(); envoyer();
})();
