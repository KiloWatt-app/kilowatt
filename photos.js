// KiloWatt : photos avant/après, gardées sur l'appareil (IndexedDB), hors export JSON.
// Base "kilowatt-photos", magasin "photos", clé id : { id, date, pose, type, blob, w, h }
"use strict";
const KW_PHOTOS = (() => {
  let dbp = null;
  function db() {
    if (!dbp) dbp = new Promise((res, rej) => {
      const rq = indexedDB.open("kilowatt-photos", 1);
      rq.onupgradeneeded = () => rq.result.createObjectStore("photos", { keyPath: "id" });
      rq.onsuccess = () => res(rq.result); rq.onerror = () => rej(rq.error);
    });
    return dbp;
  }
  const tx = async (mode, fn) => { const d = await db(); return new Promise((res, rej) => { const t = d.transaction("photos", mode); const r = fn(t.objectStore("photos")); t.oncomplete = () => res(r && r.result); t.onerror = () => rej(t.error); }); };
  const tout = () => tx("readonly", s => s.getAll()).then(l => (l || []).sort((a, b) => a.date.localeCompare(b.date)));
  const ajouter = (p) => tx("readwrite", s => s.put(p));
  const supprimer = (id) => tx("readwrite", s => s.delete(id));
  // réduit la photo (1280 px max, JPEG) pour ne pas remplir le téléphone
  async function reduire(file, max = 1280) {
    const img = await createImageBitmap(file);
    const k = Math.min(1, max / Math.max(img.width, img.height));
    const c = document.createElement("canvas"); c.width = Math.round(img.width * k); c.height = Math.round(img.height * k);
    c.getContext("2d").drawImage(img, 0, 0, c.width, c.height);
    const blob = await new Promise(r => c.toBlob(r, "image/jpeg", 0.85));
    return { blob, w: c.width, h: c.height };
  }
  return { tout, ajouter, supprimer, reduire };
})();
