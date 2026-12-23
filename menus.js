// KiloWatt : menus de la semaine et liste de courses.
// Recettes types tirées des règles du plan (protéine à chaque repas, assiette moitié légumes,
// 1 c. à soupe d'huile max). Calories et protéines recalculées avec la table Ciqual.
// Items : [code Ciqual, grammes, rayon, féculent ajustable ?]
"use strict";

const KW_MENUS = (() => {
  const R = {
    // petits-déjeuners
    P1: { nom: "Œufs, pain complet, fruit", moment: "Petit-déjeuner", items: [[22000, 100, "Frais"], [7110, 60, "Épicerie", 1], [13039, 150, "Fruits et légumes"], [18004, 150, "Boissons"]] },
    P2: { nom: "Fromage blanc 0 %, flocons d'avoine, banane", moment: "Petit-déjeuner", items: [[19644, 200, "Frais"], [32140, 40, "Épicerie", 1], [13005, 120, "Fruits et légumes"]] },
    P3: { nom: "Yaourt, pain complet, orange", moment: "Petit-déjeuner", items: [[19593, 250, "Frais"], [7110, 60, "Épicerie", 1], [13034, 150, "Fruits et légumes"], [18004, 150, "Boissons"]] },
    // déjeuners
    M1: { nom: "Poulet, riz, haricots verts", moment: "Déjeuner", items: [[36018, 150, "Boucherie"], [9104, 150, "Épicerie", 1], [20030, 200, "Surgelés"], [17270, 10, "Épicerie"]] },
    M2: { nom: "Dinde, pâtes, courgettes", moment: "Déjeuner", items: [[36306, 150, "Boucherie"], [9811, 150, "Épicerie", 1], [20021, 200, "Fruits et légumes"], [17270, 10, "Épicerie"]] },
    M3: { nom: "Salade thon, pommes de terre, tomates", moment: "Déjeuner", items: [[26181, 120, "Épicerie"], [4003, 200, "Fruits et légumes", 1], [20385, 150, "Fruits et légumes"], [25604, 80, "Fruits et légumes"], [17270, 10, "Épicerie"], [19644, 100, "Frais"]] },
    M4: { nom: "Steak haché 5 %, pommes de terre, brocolis", moment: "Déjeuner", items: [[6251, 125, "Boucherie"], [4003, 250, "Fruits et légumes", 1], [20351, 200, "Surgelés"], [17270, 5, "Épicerie"]] },
    M5: { nom: "Lentilles, poulet, carottes", moment: "Déjeuner", items: [[36018, 120, "Boucherie"], [20360, 200, "Épicerie", 1], [20009, 150, "Fruits et légumes"], [17270, 5, "Épicerie"]] },
    // collations
    C1: { nom: "Fromage blanc 0 % et amandes", moment: "Collation", items: [[19644, 150, "Frais"], [15000, 20, "Épicerie"]] },
    C2: { nom: "Fromage blanc 0 % et pomme", moment: "Collation", items: [[19644, 150, "Frais"], [13039, 150, "Fruits et légumes"]] },
    // dîners
    S1: { nom: "Cabillaud, riz, haricots verts, yaourt", moment: "Dîner", items: [[25997, 150, "Surgelés"], [9104, 100, "Épicerie", 1], [20030, 250, "Surgelés"], [17270, 5, "Épicerie"], [19593, 125, "Frais"]] },
    S2: { nom: "Omelette 3 œufs, salade, pain complet", moment: "Dîner", items: [[22000, 150, "Frais"], [25604, 100, "Fruits et légumes"], [20385, 150, "Fruits et légumes"], [7110, 40, "Épicerie", 1], [17270, 5, "Épicerie"]] },
    S3: { nom: "Saumon, pâtes, brocolis", moment: "Dîner", items: [[25996, 120, "Surgelés"], [9811, 100, "Épicerie", 1], [20351, 250, "Surgelés"]] },
    S4: { nom: "Dinde, pommes de terre, courgettes, yaourt", moment: "Dîner", items: [[36306, 150, "Boucherie"], [4003, 150, "Fruits et légumes", 1], [20021, 250, "Fruits et légumes"], [17270, 5, "Épicerie"], [19593, 125, "Frais"]] },
    // week-end
    W1: { nom: "Brunch : 3 œufs brouillés, pain complet, tomates, fruit", moment: "Petit-déjeuner", items: [[22000, 150, "Frais"], [7110, 60, "Épicerie", 1], [20385, 150, "Fruits et légumes"], [13034, 150, "Fruits et légumes"], [17270, 5, "Épicerie"]] },
    PL: { nom: "Repas plaisir (une assiette, pas de resservice)", moment: "Dîner", items: [], budget: 900 }
  };
  const MARGE = 150;
  const MOMENTS = ["Petit-déjeuner", "Déjeuner", "Collation", "Dîner"];
  const parMoment = (m) => Object.entries(R).filter(([, r]) => r.moment === m).map(([k]) => k);

  function lundi(d = new Date()) { const x = new Date(d); x.setHours(12); x.setDate(x.getDate() - ((x.getDay() + 6) % 7)); return x; }
  const isoD = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);

  function planDefaut(debut) {
    const choix = {};
    for (let i = 0; i < 7; i++) {
      choix[i + "|Petit-déjeuner"] = i >= 5 ? "W1" : ["P1", "P2", "P3"][i % 3];
      choix[i + "|Déjeuner"] = ["M1", "M2", "M3", "M4", "M5"][i % 5];
      choix[i + "|Collation"] = ["C1", "C2"][i % 2];
      choix[i + "|Dîner"] = i === 6 ? "PL" : ["S1", "S2", "S3", "S4"][i % 4];
    }
    return { debut, choix, coches: {} };
  }

  // contenu d'un créneau : recette type ou repas favori
  function contenu(id) {
    if (!id) return null;
    if (id.startsWith("fav:")) {
      const f = data.favoris.find(x => x.id === id.slice(4)); if (!f) return null;
      return { nom: "★ " + f.nom, items: (f.items || []).filter(i => typeof i.code === "number").map(i => [i.code, i.g, "Divers"]), kcalFixe: f.kcal, protFixe: f.proteines, fav: f };
    }
    const r = R[id]; if (!r) return null;
    return { nom: r.nom, items: r.items, budget: r.budget };
  }
  function valeurs(items) {
    let kcal = 0, p = 0;
    for (const [code, g] of items) { const row = KW_ALIM.parCode(code); if (!row) continue; const v = KW_ALIM.valeurs(row, g); kcal += v.kcal || 0; p += v.proteines || 0; }
    return { kcal: Math.round(kcal), proteines: Math.round(p) };
  }
  // ajuste les féculents de la journée pour viser la cible moins 150 kcal de marge (lait, sauce, fruit en plus, comme le plan)
  function journee(menu, i) {
    const cible = +data.profil.kcalCible ? +data.profil.kcalCible - MARGE : null;
    const slots = MOMENTS.map(m => ({ m, id: menu.choix[i + "|" + m], c: contenu(menu.choix[i + "|" + m]) }));
    const tot = () => slots.reduce((a, s) => { if (!s.c) return a; if (s.c.budget) return { kcal: a.kcal + s.c.budget, p: a.p }; if (s.c.fav) return { kcal: a.kcal + (s.c.kcalFixe || 0), p: a.p + (s.c.protFixe || 0) }; const v = valeurs(s.items || s.c.items); return { kcal: a.kcal + v.kcal, p: a.p + v.proteines }; }, { kcal: 0, p: 0 });
    for (const s of slots) if (s.c) s.items = s.c.items.map(x => x.slice());
    let t = tot(), facteur = 1;
    if (cible) {
      const fec = slots.flatMap(s => (s.c && !s.c.fav && !s.c.budget) ? s.items.filter(x => x[3]) : []);
      const kf = valeurs(fec).kcal;
      if (kf > 0) {
        facteur = Math.max(0.5, Math.min(1.8, 1 + (cible - t.kcal) / kf));
        for (const x of fec) x[1] = Math.round(x[1] * facteur / 5) * 5;
        t = tot();
      }
    }
    return { slots, kcal: t.kcal, proteines: t.p, facteur };
  }

  function courses(menu) {
    const agg = {};
    for (let i = 0; i < 7; i++) for (const s of journee(menu, i).slots) {
      if (!s.c || s.c.budget) continue;
      for (const [code, g, rayon] of s.items) { if (rayon === "Boissons") continue; const k = code; agg[k] = agg[k] || { code, g: 0, rayon }; agg[k].g += g; }
    }
    const parRayon = {};
    for (const a of Object.values(agg)) { const row = KW_ALIM.parCode(a.code); if (!row) continue; (parRayon[a.rayon] = parRayon[a.rayon] || []).push({ ...a, nom: row[1] }); }
    return parRayon;
  }

  return { MARGE, R, MOMENTS, parMoment, lundi, isoD, planDefaut, contenu, journee, courses, valeurs };
})();
