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
