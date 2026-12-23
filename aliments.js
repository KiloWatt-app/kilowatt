// KiloWatt : reconnaissance des aliments et calcul des calories.
// Valeurs nutritionnelles : table Ciqual de l'Anses (data/ciqual.json), pour 100 g.
// Les poids "à l'unité" ci-dessous sont des quantités SUPPOSÉES, toujours affichées
// comme telles dans l'appli pour que l'utilisateur les corrige.
"use strict";

const KW_ALIM = (() => {
  let DB = null;          // { aliments: [[code, nom, groupe, kcal, prot, gluc, lip, fib], ...], source }
  let IDX = null;         // index de recherche
  let loading = null;

  const STOP = new Set("de du des d l la le les un une au aux a avec et en sans pour sur mon ma mes son sa ses peu petit petite gros grosse bon bonne".split(" "));
  const NOMBRES = { un: 1, une: 1, deux: 2, trois: 3, quatre: 4, cinq: 5, six: 6, sept: 7, huit: 8, neuf: 9, dix: 10, demi: 0.5, demie: 0.5 };

  // contenants : quantité supposée en g (ou ml, compté 1 ml = 1 g)
  const CONTENANTS = [
    [/^(cuilleres?|cuill|c) ?(a|à)? ?soupe$|^cas$|^cs$/, 15, "cuillère à soupe"],
    [/^(cuilleres?|cuill|c) ?(a|à)? ?cafe$|^cac$|^cc$/, 5, "cuillère à café"],
    [/^verres?$/, 200, "verre"],
    [/^tasses?$/, 200, "tasse"],
    [/^bols?$/, 250, "bol"],
    [/^assiettes?$/, 250, "assiette"],
    [/^canettes?$/, 330, "canette"],
    [/^pots?$/, 125, "pot"],
    [/^poignees?$/, 30, "poignée"],
    [/^tranches?$/, 30, "tranche"],
    [/^carres?$/, 5, "carré"],
    [/^portions?$/, null, "portion"]
  ];
  // pièces : poids supposé d'une unité (partie mangée)
  const PIECES = [
    ["oeuf", 50], ["yaourt", 125], ["fromage blanc", 100], ["petit suisse", 60],
    ["pomme", 150], ["poire", 150], ["banane", 120], ["orange", 150], ["clementine", 60], ["mandarine", 60],
    ["kiwi", 75], ["peche", 130], ["abricot", 45], ["tomate", 120], ["avocat", 140], ["carotte", 80],
    ["croissant", 50], ["pain au chocolat", 65], ["biscotte", 8], ["baguette", 250], ["tranche", 30],
    ["steak hache", 100], ["saucisse", 100], ["chipolata", 50], ["merguez", 50], ["escalope", 120],
    ["filet de poulet", 130], ["cuisse de poulet", 150], ["blanc de poulet", 130], ["jambon", 40],
    ["camembert", 30], ["portion", 30], ["carre de chocolat", 5], ["biscuit", 10], ["compote", 100],
    ["pizza", 400], ["sandwich", 250], ["burger", 200], ["hamburger", 200], ["crepe", 60], ["galette", 80]
  ];

  const norm = (s) => String(s || "").toLowerCase().replace(/œ/g, "oe").replace(/æ/g, "ae")
    .normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/[^a-z0-9.,/% ]+/g, " ").replace(/(\d) %/g, "$1%").replace(/\s+/g, " ").trim();
  // aliment choisi par défaut quand on écrit juste le mot (choix du type d'aliment, valeurs = Ciqual)
  const DEFAUTS = {
    "pate": 9811, "spaghetti": 9811, "tagliatelle": 9811, "penne": 9811, "macaroni": 9811, "coquillette": 9811,
    "riz": 9104, "poulet": 36018, "blanc poulet": 36018, "filet poulet": 36018, "pain": 7000, "baguette": 7001,
    "yaourt": 19593, "cafe": 18004, "jambon": 28910, "pomme terre": 4003, "patate": 4003, "haricot vert": 20030,
    "coca": 18018, "cola": 18018, "salade": 25604, "salade verte": 25604, "pain complet": 7110
  };
  const DEFAUTS_NOMS = {
    "oeuf": "Oeuf dur", "pomme": "Pomme, chair et peau, crue", "banane": "Banane, chair sans peau, crue",
    "the": "Thé infusé, sans sucres ajoutés", "steak hache": "Boeuf, steak haché 15% MG cuit", "steak": "Boeuf, steak haché 15% MG cuit",
    "lentille": "Lentille, bouillie/cuite à l'eau (aliment moyen)", "fromage": "Fromage (aliment moyen)",
    "lait": "Lait, sans précision sur la teneur en matière grasse, UHT (aliment moyen)",
    "beurre": "Beurre ou assimilé sans précision sur la teneur en matière grasse, doux (aliment moyen)",
    "saumon": "Saumon, cuit, sans précision (aliment moyen)", "cabillaud": "Cabillaud, cuit, sans précision (aliment moyen)",
    "compote": "Compote de pomme, sans précision sur la teneur en sucres ni sur le rayon (aliment moyen)",
    "courgette": "Courgette, chair et peau, cuite", "eau": "Eau du robinet", "sucre": "Sucre blanc",
    "huile": "Huile d'olive vierge extra", "thon": "Thon albacore, au naturel, appertisé, égoutté",
    "dinde": "Dinde, escalope grillée/poêlée", "escalope dinde": "Dinde, escalope grillée/poêlée", "flocon avoine": "Flocons d'avoine"
  };
  let DEF = {};
  const stem = (w) => (w.length > 3 && /[sx]$/.test(w) ? w.slice(0, -1) : w);
  const toks = (s) => norm(s).replace(/\b(d|l|qu) /g, " ").split(" ").filter(w => w && !STOP.has(w) && !/^[\d.,/]+$/.test(w)).map(stem);

  async function charger(url = "data/ciqual.json") {
    if (DB) return DB;
    if (!loading) loading = fetch(url).then(r => { if (!r.ok) throw new Error("HTTP " + r.status); return r.json(); })
      .then(d => { setDB(d); return DB; })
      .catch(e => { loading = null; throw e; });
    return loading;
  }
  function setDB(d) {
    DB = d;
    DEF = {};
    for (const [k, c] of Object.entries(DEFAUTS)) { const r = d.aliments.find(x => x[0] === c); if (r) DEF[toks(k).join(" ")] = r; }
    for (const [k, n] of Object.entries(DEFAUTS_NOMS)) { const r = d.aliments.find(x => x[1] === n); if (r) DEF[toks(k).join(" ")] = r; }
    IDX = d.aliments.map(r => {
      const parts = norm(r[1]).split(",");
      const tete = toks(parts[0]);
      return { r, tete, tous: toks(r[1]), n: norm(r[1]) };
    });
  }
  const pret = () => !!DB;
  const parCode = (code) => DB && DB.aliments.find(r => r[0] === code) || null;

  // classe les aliments Ciqual pour une requête texte
  function chercher(q, max = 8) {
    if (!IDX) return [];
    const qt = toks(q);
    if (!qt.length) return [];
    const qn = norm(q);
    const veutCru = /\bcru/.test(qn), veutCuit = /\bcuit/.test(qn);
    const res = [];
    for (const it of IDX) {
      let s = 0, manquants = 0;
      qt.forEach((w, i) => {
        if (it.tete.includes(w)) s += it.tete[0] === w ? 5 : 3;
        else if (it.tous.includes(w)) s += 2;
        else if (w.length >= 3 && it.tous.some(t => t.startsWith(w))) s += 1;
        else manquants++;
      });
      if (s === 0) continue;
      s -= manquants * 2.5;
      s -= Math.max(0, it.tous.length - qt.length) * 0.25;   // préfère les noms courts et génériques
      // ce qu'on mange est cuit par défaut (viande, poisson, féculents, légumineuses), sauf fruits, légumes crus, charcuterie crue
      if (!veutCru && /\bcru(e|s|es)?\b/.test(it.n) && !/fruits|legumes crus|jambons secs|salade/.test(norm(it.r[2]))) s -= 1.5;
      if (veutCuit && /\bcuit/.test(it.n)) s += 1;
      if (veutCru && /\bcru/.test(it.n)) s += 1;
      if (/deshydrate|en poudre|lyophilise|appertise|surgele|preemballe|pour bebe|infantile|nourrisson|\bsec\b|\bseche|\bseche\b|plantain|\bson\b/.test(it.n) && !qt.some(w => it.n.includes(w) && /sec|poudre|surgel|appert|plantain|son/.test(w))) s -= 2;
      if (/aliment moyen/.test(it.n)) s += 1;
      res.push([s, it.r]);
    }
    res.sort((a, b) => b[0] - a[0] || a[1][1].length - b[1][1].length);
    let out = res.slice(0, max).map(x => x[1]);
    const d = DEF[qt.join(" ")];
    if (d) out = [d, ...out.filter(x => x !== d)].slice(0, max);
    return out;
  }

  // "200 g de poulet, riz et 1 yaourt" -> [{texte, quantite (g), suppose, base}]
  function decouper(texte) {
    return String(texte || "").split(/[,;+\n]| et | puis | avec /i).map(s => s.trim()).filter(Boolean).map(analyserSegment);
  }
  function analyserSegment(seg) {
    let s = norm(seg).replace(/(\d),(\d)/g, "$1.$2");
    let q = null, unite = null, suppose = false, detail = "";
    // nombre + unité de masse/volume
    let m = s.match(/(\d+(?:\.\d+)?|\d+\/\d+)\s*(kg|kilos?|grammes?|gr|g|ml|cl|dl|litres?|l)\b/);
    if (m) {
      const n = m[1].includes("/") ? m[1].split("/").reduce((a, b) => a / b) : +m[1];
      const f = { kg: 1000, kilo: 1000, kilos: 1000, g: 1, gr: 1, gramme: 1, grammes: 1, ml: 1, cl: 10, dl: 100, l: 1000, litre: 1000, litres: 1000 }[m[2]];
      q = n * f; unite = "g";
      if (/ml|cl|dl|^l$|litre/.test(m[2])) { suppose = true; detail = "1 ml compté 1 g"; }
      s = s.replace(m[0], " ");
    }
    let nb = null;
    const sansPct = s.replace(/\d+(?:\.\d+)?%/g, " ");
    if (q == null) {
      const s0 = s; s = sansPct;
      m = s.match(/^(\d+(?:\.\d+)?|\d+\/\d+)\b/) || s.match(/\b(\d+(?:\.\d+)?)\b/);
      if (m) { nb = m[1].includes("/") ? m[1].split("/").reduce((a, b) => a / b) : +m[1]; s = s.replace(m[0], " "); }
      else {
        const w = s.split(" ").find(x => x in NOMBRES);
        if (w) { nb = NOMBRES[w]; s = s.replace(new RegExp("\\b" + w + "\\b"), " "); }
      }
      // remet les pourcentages (ex. "5%") pour la recherche
      const pct = s0.match(/\d+(?:\.\d+)?%/g); if (pct) s += " " + pct.join(" ");
    }
    s = s.replace(/\s+/g, " ").trim();
    // contenant ("2 cuillères à soupe d'huile", "1 bol de soupe")
    if (q == null) {
      const mots = s.split(" ");
      for (let len = 3; len >= 1 && q == null; len--) {
        const tete = mots.slice(0, len).join(" ");
        const c = CONTENANTS.find(([re]) => re.test(tete));
        if (c && c[1] != null) {
          q = (nb || 1) * c[1]; suppose = true; detail = `${nb || 1} ${c[2]} ≈ ${c[1]} g`;
          s = mots.slice(len).join(" ");
        } else if (c) { s = mots.slice(len).join(" "); }
      }
    }
    const base = s.replace(/^(d |de |du |des )/, "").trim();
    if (q == null) {
      const p = PIECES.find(([k]) => (" " + base + " ").includes(" " + k) );
      if (p) { q = (nb || 1) * p[1]; suppose = true; detail = `${nb || 1} × ${p[1]} g`; }
      else if (nb != null) { q = nb * 100; suppose = true; detail = `${nb} × 100 g (poids inconnu)`; }
      else { q = 100; suppose = true; detail = "quantité non précisée : 100 g"; }
    }
    return { texte: seg, base: base || seg, quantite: Math.round(q), suppose, detail };
  }

  // valeurs pour une quantité donnée (null si la table n'a pas la valeur)
  function valeurs(row, g) {
    const f = g / 100, v = (x) => x == null ? null : Math.round(x * f * 10) / 10;
    return { kcal: row[3] == null ? null : Math.round(row[3] * f), proteines: v(row[4]), glucides: v(row[5]), lipides: v(row[6]) };
  }

  return { charger, setDB, pret, chercher, decouper, analyserSegment, valeurs, parCode, norm, source: () => DB && DB.source };
})();
if (typeof module !== "undefined") module.exports = KW_ALIM;
