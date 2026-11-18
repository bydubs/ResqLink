import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import { getAuth, signInWithEmailAndPassword, signOut, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import { getFirestore, collection, doc, getDoc, getDocs, setDoc, updateDoc, deleteDoc, onSnapshot, query, where,
  orderBy, limit, writeBatch, deleteField } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";

// Same Firebase project as the Android app (values from app/google-services.json; not secret, rules protect the data).
const app = initializeApp({ apiKey: "AIzaSyC8Hga4z0z-Kz3w1SlthpD5MwLgDDeXw9k", authDomain: "rescuecircle-2faa6.firebaseapp.com", projectId: "rescuecircle-2faa6" });
const auth = getAuth(app), db = getFirestore(app);

const EXPIRY_MS = 95 * 60_000; // same as Report.EXPIRY_MS in the app
const OUTSIDE = "Outside coverage";
const VERIFY = { confirmed: "Confirmed real", false_alarm: "False alarm", unreachable: "No answer", wrong_number: "Wrong number" };
const AGENCIES = [ // same agencies as model/Agency.kt: department is what a label stores, code is the short tag
  { dept: "Fire", code: "BFP", color: "#d32f2f", blurb: "Fire and Rescue Operation" }, { dept: "Crime", code: "PNP", color: "#1565c0", blurb: "Law Enforcement and Safety" },
  { dept: "Disaster", code: "MDRRMO", color: "#e65100", blurb: "Disaster Response Coordination" }, { dept: "Accident", code: "Accident", color: "#a66f00", blurb: "Humanitarian and First Aid Response" },
  { dept: "Medical", code: "DOH", color: "#2e7d32", blurb: "Medical Services" }, { dept: "LGU", code: "LGU", color: "#546e7a", blurb: "Local Government Unit" }];
const TYPE_DEPT = { fire: "Fire", crime: "Crime", medical: "Medical", flood: "Disaster", accident: "Accident" };
const TYPE_NAME = { fire: "Fire incident", crime: "Crime incident", medical: "Medical assist", flood: "Flood rescue", accident: "Accident", other: "Other incident" };
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

let me = null;          // { uid, cc, barangay, name }
let areas = [];         // [{name, rings:[[[lat,lon]...]]}]
let rows = { sos: [], report: [] };
const CITY = { Taguig: "#d32f2f", Pateros: "#1565c0" }, GREY = "#8a90a0";
const boxIcon = (c) => L.divIcon({ className: "", iconSize: [16, 16], html: `<div class="bbox" style="background:${c}"></div>` });
// The Taguig barangays; every other barangay is one of Pateros's ten (an outline's middle can fall outside its own city's border)
const TAGUIG_BRGY = new Set(["Pembo", "Comembo", "Fort Bonifacio", "West Rembo", "East Rembo"]);
let bPolys = [], bPos = {}, editBoxes = false; // barangay outlines on the map: { name, ring, p, city, m }; bPos = box positions the Command Center dragged
// A barangay with an approved admin takes its city's colour (Pateros blue, Taguig red); one with none stays grey.
// Each barangay also gets a box icon at its position, in the same colour, naming its admins on hover.
// One barangay's box on a map (i: 0 = live map, 1 = Stations map). Movable boxes save where they are dropped, and only move in edit mode.
function putBox(b, i, target, movable, at, c, tip) {
  if (!target) return;
  let m = (b.ms ||= [])[i];
  if (!m) {
    m = b.ms[i] = L.marker(at, { zIndexOffset: -500, draggable: movable }).addTo(target);
    if (movable) {
      if (!editBoxes) m.dragging.disable();
      m.on("dragend", () => { const { lat, lng } = m.getLatLng(); setDoc(doc(db, "barangay_positions", b.name), { latitude: lat, longitude: lng, updatedAt: Date.now() }).catch((e) => { alert("Could not save the position: " + (e.code || e.message)); paintBarangays(); }); });
    }
  } else if (!m.dragging?._draggable?._moving) m.setLatLng(at);
  m.setIcon(boxIcon(c)).unbindTooltip().bindTooltip(tip);
}
function paintBarangays() {
  const admOf = (n) => admins.filter((a) => a.approved && String(a.barangay || "").toLowerCase() === n.toLowerCase());
  for (const b of bPolys) {
    const mine = admOf(b.name), on = mine.length > 0, c = on ? (TAGUIG_BRGY.has(b.name) ? CITY.Taguig : CITY.Pateros) : GREY;
    b.p.setStyle({ color: c, weight: on ? 3 : 2 });
    const at = bPos[b.name] || [b.ring.reduce((t, q) => t + q[0], 0) / b.ring.length, b.ring.reduce((t, q) => t + q[1], 0) / b.ring.length]; // dragged spot, else the outline's middle
    const tip = `${b.name}<br>${on ? mine.map((a) => a.displayName || a.email).join(", ") : "No admin yet"}`;
    putBox(b, 0, map, false, at, c, tip); putBox(b, 1, stMap, !!me.cc, at, c, tip); // the Stations map is the one the Command Center edits
  }
}
let admins = [], stations = [], users = [], editUid = null, selected = null, unsubs = [];
let map, miniMap, layer, trailLayer, liveMarker, liveUnsub, page = "queue", filter = "active", pendingDept = null;
const userCache = {}, openDone = new Set();

// ───────── sign in ─────────
$("loginForm").onsubmit = async (e) => {
  e.preventDefault(); $("loginErr").textContent = ""; loading(true, "Checking your account…");
  try { await signInWithEmailAndPassword(auth, $("email").value.trim(), $("password").value); }
  catch (err) { loading(false); $("loginErr").textContent = "Could not sign in: " + (err.code || err.message); }
};
const loading = (on, text) => { $("loading").hidden = !on; if (text) $("loadingText").textContent = text; };
$("logout").onclick = () => signOut(auth);

onAuthStateChanged(auth, async (user) => {
  unsubs.forEach((u) => u()); unsubs = [];
  $("app").hidden = !user; $("login").hidden = !!user;
  if (!user) return loading(false);
  loading(true, "Checking your account…");
  try {
    me = await resolveRole(user);
  } catch (err) { me = null; console.error(err); }
  if (!me) { loading(false); $("loginErr").textContent = "This account is not an approved admin or Command Center."; $("app").hidden = true; $("login").hidden = false; return signOut(auth); }
  loading(true, "Loading the emergency queue…");
  try { await start(); } finally { loading(false); }
});

async function resolveRole(user) {
  if (user.email && user.emailVerified) {
    const cc = await getDoc(doc(db, "command_center_accounts", user.email.toLowerCase()));
    if (cc.exists() && cc.data().approved !== false) return { uid: user.uid, cc: true, name: cc.data().displayName || user.email };
  }
  const a = await getDoc(doc(db, "admins", user.uid));
  if (a.exists() && a.data().approved === true) return { uid: user.uid, cc: false, barangay: a.data().barangay || "", name: a.data().displayName || user.email };
  return null;
}

// ───────── geometry ─────────
function inRing(ring, lat, lon) { // ray casting, same as Areas.contains
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [yi, xi] = ring[i], [yj, xj] = ring[j];
    if ((yi > lat) !== (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}
const hasLoc = (r) => r.latitude != null && r.longitude != null && !(r.latitude === 0 && r.longitude === 0);
function barangayOf(r) {
  if (r.barangay) return r.barangay;
  if (!hasLoc(r)) return null;
  return areas.find((a) => a.rings.some((g) => inRing(g, r.latitude, r.longitude)))?.name ?? OUTSIDE;
}
function visible(r) {
  if (me.cc) return true;
  if ((r.sentTo || []).includes(me.barangay)) return true;
  if (!me.barangay || !areas.length) return true;
  const b = barangayOf(r);
  return !b || b === OUTSIDE || b.toLowerCase() === me.barangay.toLowerCase();
}


// ───────── start ─────────
const TITLES = { queue: ["Emergency operations", "Command overview"], dept: ["Dispatch workflow", "Assign department"], track: ["Live tracking", "Live tracking"],
  done: ["Incident archive", "Completed reports"], admins: ["Command center", "Admins"], stations: ["Command center", "Stations"], numbers: ["Command center", "SOS numbers"], users: ["Command center", "Users"] };
const status = (r) => r.status || "pending";
const isDone = (r) => status(r) === "completed" || status(r) === "acknowledged";
const expired = (r, now) => (status(r) === "pending" || status(r) === "immediate") && r.timestamp > 0 && now - Math.max(r.timestamp, r.handedOnAt || 0) > EXPIRY_MS;
const allRows = () => [...rows.sos, ...rows.report].filter(visible);
const find = (k) => [...rows.sos, ...rows.report].find((r) => r.col + "/" + r.id === k);
const keyOf = (r) => r.col + "/" + r.id;
const incident = (r) => (r.kind === "sos" ? "SOS" : TYPE_NAME[r.type] || "Incident");
const deptOf = (r) => r.label || (r.kind === "report" && TYPE_DEPT[r.type]) || r.department || "";
const codeOf = (r) => { const d = deptOf(r).toLowerCase(), a = AGENCIES.find((x) => x.dept.toLowerCase() === d || x.code.toLowerCase() === d); return a ? a.code : deptOf(r) || (r.kind === "sos" ? "SOS" : "—"); };
const colorOf = (r) => { if (r.kind === "sos") return "#b80f0a"; const d = deptOf(r).toLowerCase(); return AGENCIES.find((x) => x.dept.toLowerCase() === d || x.code.toLowerCase() === d)?.color || "#6b7280"; };
const isVerified = (r) => r.verification && r.verification !== "unverified";
const initials = (n) => (String(n || "?").split(/\s+/).map((w) => w[0]).slice(0, 2).join("") || "?").toUpperCase();
const phoneOf = (r) => userCache[r.userId]?.phone || userCache[r.userId]?.contact || r.victimContact || (r.source ? r.userId : "") || "—";
const pad2 = (n) => String(n).padStart(2, "0");
const dotOf = (r) => (isDone(r) ? "" : status(r) === "responding" ? "green" : r.kind === "sos" || status(r) === "immediate" ? "red" : "amber");
function ago(ts) { const m = Math.max(0, Math.round((Date.now() - ts) / 60000)); return m < 1 ? "just now" : m < 60 ? m + " min ago" : m < 1440 ? Math.round(m / 60) + " h ago" : new Date(ts).toLocaleDateString(); }
const sysOk = (ok) => { $("sys").classList.toggle("bad", !ok); $("sysText").textContent = ok ? "All systems operational" : "Cannot reach the database"; $("sysTime").textContent = "Last update " + new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }); };

async function start() {
  $("who").textContent = me.name; $("role").textContent = (me.cc ? "Command Center" : "Barangay admin") + (me.barangay ? " · " + me.barangay : ""); $("avatar").textContent = initials(me.name);
  document.querySelectorAll(".cc").forEach((b) => (b.hidden = !me.cc));
  areas = (await (await fetch("barangays.json")).json()).areas || [];
  $("doneDept").innerHTML = '<option value="">All departments</option>' + AGENCIES.map((a) => `<option value="${a.code}">${a.dept} · ${a.code}</option>`).join("");
  if (!map) {
    map = L.map("map").setView([14.5547, 121.0244], 13);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19, attribution: "© OpenStreetMap contributors" }).addTo(map);
    layer = L.layerGroup().addTo(map); trailLayer = L.layerGroup().addTo(map);
    // Same borders as the app: the Taguig and Pateros outline (dashed) and each Pateros barangay (thin)
    const borders = (list, style, tip) => list.forEach((x) => x.rings.forEach((ring) => { const p = L.polygon(ring, { fill: false, ...style(x) }).addTo(map); if (tip) p.bindTooltip(x.name, { sticky: true }); else return; bPolys.push({ name: x.name, ring, p }); }));
    borders(areas, () => ({ color: GREY, weight: 2, opacity: 0.9 }), true);
    try {
      const cities = (await (await fetch("coverage.json")).json()).areas || [];
      borders(cities, (x) => ({ color: CITY[x.name] || GREY, weight: 3.5 }), false);
    } catch (e) { console.warn("coverage.json", e); }
    paintBarangays();
    const legend = L.control({ position: "bottomright" });
    legend.onAdd = () => { const d = L.DomUtil.create("div", "legend"); d.innerHTML = [["Taguig", CITY.Taguig], ["Pateros", CITY.Pateros], ["Barangay with no admin", GREY]].map(([t, c]) => `<div><i style="border-color:${c}"></i>${t}</div>`).join(""); return d; };
    legend.addTo(map);
  }
  for (const [kind, col] of [["sos", "sos_requests"], ["report", "reports"]])
    unsubs.push(onSnapshot(collection(db, col), (s) => { rows[kind] = s.docs.map((d) => ({ id: d.id, kind, col, ...d.data() })); sysOk(true); renderAll(); },
      (e) => { sysOk(false); console.error(col, e.code); }));
  unsubs.push(onSnapshot(collection(db, "barangay_positions"), (s) => { bPos = Object.fromEntries(s.docs.map((d) => [d.id, [d.data().latitude, d.data().longitude]])); paintBarangays(); },
    (e) => console.warn("barangay_positions", e.code)));
  unsubs.push(onSnapshot(collection(db, "admins"), (s) => { admins = s.docs.map((d) => ({ id: d.id, ...d.data() })); paintBarangays(); if (me.cc) { renderAdmins(); renderStations(); } },
    (e) => console.warn("admins", e.code)));
  if (me.cc) {
    unsubs.push(onSnapshot(collection(db, "barangay_stations"), (s) => { stations = s.docs.map((d) => ({ id: d.id, ...d.data() })); renderStations(); }));
    unsubs.push(onSnapshot(collection(db, "users"), (s) => { users = s.docs.map((d) => ({ id: d.id, ...d.data() })); renderUsers(); }));
  }
  renderNumbers(); go("queue");
}

function go(p) {
  page = p;
  document.querySelectorAll("#nav button").forEach((b) => b.classList.toggle("on", b.dataset.p === p));
  document.querySelectorAll(".page").forEach((s) => (s.hidden = s.id !== "p-" + p));
  const r = selected && find(selected);
  $("eyebrow").textContent = p === "track" && r ? "Case #" + r.id.slice(0, 8) : TITLES[p][0]; $("title").textContent = TITLES[p][1];
  renderAll();
  if (p === "stations") openStMap();
  if (p === "track") setTimeout(() => { map.invalidateSize(); if (r && hasLoc(r)) map.setView([r.latitude, r.longitude], 16); }, 0);
}
document.querySelectorAll("#nav button").forEach((b) => (b.onclick = () => go(b.dataset.p)));
$("fActive").onclick = () => { filter = "active"; $("fActive").classList.add("on"); $("fDone").classList.remove("on"); renderAll(); };
$("fDone").onclick = () => { filter = "done"; $("fDone").classList.add("on"); $("fActive").classList.remove("on"); renderAll(); };
$("doneDept").onchange = () => renderDone();

// ───────── data ─────────
// One row per sender and kind: the newest open one (as the app lists them)
function activeList() {
  const now = Date.now(), list = allRows().filter((r) => !isDone(r) && !expired(r, now)), newest = new Map();
  for (const r of list) if (r.userId) { const k = r.kind + r.userId; if (!newest.has(k) || newest.get(k).timestamp < r.timestamp) newest.set(k, r); }
  return list.filter((r) => !r.userId || newest.get(r.kind + r.userId) === r).sort((a, b) => b.timestamp - a.timestamp);
}
// Writes to the request and to the sender's other open requests of the same kind, like the app's updateWithRepeats.
async function write(r, fields) {
  let refs = [doc(db, r.col, r.id)];
  if (r.userId) {
    const s = await getDocs(query(collection(db, r.col), where("userId", "==", r.userId)));
    refs = refs.concat(s.docs.filter((d) => d.id !== r.id && d.data().status !== "completed").map((d) => d.ref));
  }
  for (let i = 0; i < refs.length; i += 500) { const b = writeBatch(db); refs.slice(i, i + 500).forEach((x) => b.update(x, fields)); await b.commit(); }
}
const act = (fn) => async (...a) => { try { await fn(...a); } catch (e) { alert("Failed: " + (e.code || e.message)); } };
const sendFields = (r, sentTo) => (expired(r, Date.now()) ? { sentTo, handedOnAt: Date.now() } : { sentTo }); // an overdue request restarts its clock when handed on

function select(k) {
  selected = k; pendingDept = null; const r = find(k); if (!r) return;
  if (r.userId && !r.source && !userCache[r.userId]) getDoc(doc(db, "users", r.userId)).then((d) => { userCache[r.userId] = d.data() || {}; renderAll(); }).catch(() => (userCache[r.userId] = {}));
  loadTrail(r); renderAll();
}

// ───────── render ─────────
function renderAll() {
  const act_ = activeList(), now = Date.now(), all = allRows();
  $("badge").textContent = act_.length;
  const imm = act_.filter((r) => r.kind === "sos" || status(r) === "immediate").length, resp = act_.filter((r) => status(r) === "responding");
  $("sImm").textContent = pad2(imm); $("sImmS").textContent = `+${all.filter((r) => r.timestamp >= new Date().setHours(0, 0, 0, 0)).length} today`;
  $("sResp").textContent = pad2(resp.length); $("sRespS").textContent = `${new Set(resp.map(codeOf)).size} departments`;
  const done = all.filter(isDone); $("sDone").textContent = pad2(done.length); $("sDoneS").textContent = `of ${all.length} requests`;
  if (page === "queue") { renderQueue(filter === "done" ? done.sort((a, b) => b.timestamp - a.timestamp) : act_); renderActive(); }
  if (page === "dept") renderDept();
  if (page === "track") renderCase();
  if (page === "done") renderDone();
  if (page === "track" || map) drawMarkers(act_);
}
function renderQueue(list) {
  $("rows").innerHTML = list.map((r) => `<tr class="row ${selected === keyOf(r) ? "sel" : ""}" data-k="${esc(keyOf(r))}"><td><i class="dot ${dotOf(r)}"></i></td>
    <td>${esc(r.userName || "Unknown")}<small>${esc(r.victimContact || "")}</small></td><td>${esc(incident(r))}</td><td><span class="tag" style="background:${colorOf(r)};color:#fff">${esc(codeOf(r))}</span></td>
    <td>${esc(r.address || (hasLoc(r) ? r.latitude.toFixed(4) + ", " + r.longitude.toFixed(4) : "No location"))}${(r.sentTo || []).length ? `<small>Sent to ${esc(r.sentTo.join(", "))}</small>` : r.assignedName ? `<small>Assigned to ${esc(r.assignedName)}</small>` : ""}</td>
    <td><small>${esc(ago(r.timestamp))}</small></td></tr>`).join("") || `<tr><td colspan="6" class="muted">Nothing to show</td></tr>`;
  $("rows").querySelectorAll("tr[data-k]").forEach((tr) => (tr.onclick = () => select(tr.dataset.k)));
}
function renderActive() {
  const el = $("active"), r = selected && find(selected);
  if (miniMap) { miniMap.remove(); miniMap = null; }
  if (!r) { el.innerHTML = `<p class="muted">Pick a request to see its details here.</p>`; return; }
  const high = r.kind === "sos" || status(r) === "immediate";
  el.innerHTML = `<div class="head"><span><i class="dot red"></i> <span class="eyebrow">Active response</span></span><small>Case #${esc(r.id.slice(0, 8))}</small></div>
    <div class="who"><div class="avatar big">${esc(initials(r.userName))}</div><div><h2>${esc(r.userName || "Unknown")}</h2><span class="muted">${esc(incident(r))} request</span><br><span class="${high ? "hi" : "muted"}">${high ? "High priority" : "Normal priority"}</span></div></div>
    <div class="kv"><div><span>Contact</span>${esc(phoneOf(r))}</div><div><span>Barangay</span>${esc(barangayOf(r) || "—")}</div><div><span>Received</span>${esc(ago(r.timestamp))}</div><div><span>Call-back</span>${esc(VERIFY[r.verification] || "Not verified")}</div></div>
    ${hasLoc(r) ? `<div class="mini" id="mini"></div>` : `<p class="muted">No location on this request.</p>`}<button id="openTrack" class="btn dark">Open live tracking</button>`;
  if (hasLoc(r)) {
    miniMap = L.map("mini", { zoomControl: false, attributionControl: false }).setView([r.latitude, r.longitude], 16);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19 }).addTo(miniMap);
    L.circleMarker([r.latitude, r.longitude], { radius: 10, color: "#fff", weight: 3, fillColor: "#b80f0a", fillOpacity: 1 }).addTo(miniMap);
  }
  $("openTrack").onclick = () => go("track");
}

// Departments: the label (which agency it is for) and, once verified, the barangays it goes to
function renderDept() {
  const r = selected && find(selected), el = $("summary");
  $("units").innerHTML = AGENCIES.map((a) => `<button class="unit ${pendingDept === a.dept ? "on" : ""}" data-d="${a.dept}"><span class="code">${esc(a.code.slice(0, 4))}</span><strong>${a.dept}</strong><small>${esc(a.blurb)}</small></button>`).join("");
  $("units").querySelectorAll("[data-d]").forEach((b) => (b.onclick = () => { pendingDept = b.dataset.d; renderDept(); }));
  if (!r) { el.innerHTML = `<div class="eyebrow">Dispatch summary</div><p>Pick a request in the Emergency queue first.</p>`; return; }
  if (pendingDept === null) pendingDept = deptOf(r) && AGENCIES.find((a) => a.dept === deptOf(r) || a.code === deptOf(r))?.dept || null;
  const ag = AGENCIES.find((a) => a.dept === pendingDept), sent = r.sentTo || [];
  el.innerHTML = `<div class="eyebrow">Dispatch summary</div><div class="line"><span></span></div><small>Incident</small><h2>${esc(incident(r))} · ${esc(r.userName || "Unknown")}</h2>
    <small>Selected unit</small><div>${ag ? esc(ag.dept + " · " + ag.code) : "None yet"}</div>
    ${me.cc ? (isVerified(r) || sent.length ? `<div class="line"><span>Send to barangays</span></div><div id="uSend" style="max-height:170px;overflow:auto">${areas.map((a) => `<label><input type="checkbox" value="${esc(a.name)}" ${sent.includes(a.name) ? "checked" : ""}> ${esc(a.name)}</label>`).join("")}</div>`
      : `<div class="line"><span class="muted">Verify the request first (Live tracking), then send it to barangays.</span></div>`) : ""}
    <button id="confirm" class="btn red" ${ag ? "" : "disabled"}>Confirm and dispatch</button>`;
  $("confirm").onclick = act(async () => {
    const f = { label: ag.dept }, boxes = $("uSend");
    if (boxes) Object.assign(f, sendFields(r, [...boxes.querySelectorAll("input:checked")].map((i) => i.value)));
    await write(r, f); $("confirm").textContent = "Dispatched ✓";
  });
}

// The flow: assign an admin to verify -> once verified, send to barangays -> once sent, show where it went instead of the controls.
// Distribute: pick one or more approved admins (with the station each registered); the admins of the request's own barangay start ticked.
// A barangay that already has the request is locked ticked and greyed, because a distribution can only grow, never be taken back.
const ccDist = (r) => {
  const here = barangayOf(r), sent = r.sentTo || [];
  const list = admins.filter((a) => a.approved && a.barangay).sort((a, b) => (b.barangay === here) - (a.barangay === here)).map((a) => {
    const st = stations.find((x) => x.id === a.id), locked = sent.includes(a.barangay);
    return { a, locked, on: locked || a.barangay === here, label: `${a.displayName || a.email}${st ? " · " + st.name : ""} · ${a.barangay}` };
  });
  return `<details class="dd"><summary>Distribute to admins / stations <b id="ddCount">(${list.filter((x) => x.on).length} selected)</b></summary>
    <div id="dSend">${list.map(({ a, locked, on, label }) => `<label class="${locked ? "locked" : ""}"><input type="checkbox" data-a="${esc(a.id)}" value="${esc(a.barangay)}" ${on ? "checked" : ""} ${locked ? "disabled" : ""}> ${esc(label)}${locked ? " (already sent)" : ""}</label>`).join("") || `<small class="muted">No approved admin with a barangay yet.</small>`}</div>
    <button class="btn dark" id="dDistBtn">Distribute</button></details>`;
};
const editing = new Set(); // requests whose "assigned"/"sent" summary the Command Center opened for changing
function ccStep(r) {
  const sent = (r.sentTo || []).length > 0, change = editing.has(keyOf(r));
  if (sent && !change) return `<p>Sent to <b>${esc(r.sentTo.join(", "))}</b> <button class="btn" id="dChange">Change</button></p>`;
  if (isVerified(r) || (change && sent)) return ccDist(r);
  if (r.assignedTo && !change) return `<p>Assigned to <b>${esc(r.assignedName || "an admin")}</b>, waiting for the call-back <button class="btn" id="dChange">Change</button></p>`;
  return `<select id="dAssign"><option value="">Assign to admin…</option>${admins.filter((a) => a.approved).map((a) => `<option value="${esc(a.id)}" ${r.assignedTo === a.id ? "selected" : ""}>${esc(a.displayName || a.email)}</option>`).join("")}</select>`;
}

function renderCase() {
  const el = $("case"), r = selected && find(selected);
  if (!r) { el.innerHTML = `<p class="muted">Pick a request in the Emergency queue to track it.</p><button class="btn dark" id="toQueue">Go to the queue</button>`; $("toQueue").onclick = () => go("queue"); return; }
  const prev = el.dataset.k === keyOf(r) ? el.querySelector("textarea")?.value : null; // keep a typed note across live refreshes
  const keep = el.dataset.k === keyOf(r) && $("dSend") ? { open: el.querySelector(".dd").open, on: [...$("dSend").querySelectorAll("input:checked:not(:disabled)")].map((i) => i.dataset.a) } : null;
  el.dataset.k = keyOf(r);
  $("eyebrow").textContent = "Case #" + r.id.slice(0, 8);
  el.innerHTML = `<div class="who"><div class="avatar big">${esc(initials(r.userName))}</div><div><span class="eyebrow hi">● ${isDone(r) ? "Completed" : "Live request"}</span><h2>${esc(r.userName || "Unknown")}</h2><small>${esc(incident(r))} · ${esc(status(r))}</small></div></div>
  <dl><dt>Contact number</dt><dd>${esc(phoneOf(r))}</dd><dt>Barangay</dt><dd>${esc(barangayOf(r) || "—")}</dd><dt>Received</dt><dd>${esc(new Date(r.timestamp).toLocaleString())}</dd>
  <dt>Call-back</dt><dd>${esc(VERIFY[r.verification] || "Not verified")} ${esc(r.verificationNote || "")}</dd><dt>Label</dt><dd>${esc(r.label || "—")}</dd>
  <dt>Assigned</dt><dd>${esc(r.assignedName || "—")}</dd><dt>Sent to</dt><dd>${esc((r.sentTo || []).join(", ") || "—")}</dd><dt>Responder</dt><dd>${esc(r.responderName || "—")}</dd>
  <dt>Details</dt><dd>${esc(r.reason || r.description || "—")}</dd></dl>
  <div><div class="eyebrow">Current location</div>${esc(r.address || (hasLoc(r) ? r.latitude.toFixed(5) + ", " + r.longitude.toFixed(5) : "No location"))}</div>
  ${r.photo ? `<img alt="Photo from the reporter" src="data:image/jpeg;base64,${esc(r.photo)}">` : ""}
  <div class="row2">${Object.entries(VERIFY).map(([k, v]) => `<button class="btn" data-v="${k}">${v}</button>`).join("")}</div>
  <textarea placeholder="Call-back note (optional)" rows="2"></textarea>
  ${me.cc ? `<select id="dBar"><option value="">Set barangay…</option>${areas.map((a) => `<option ${r.barangay === a.name ? "selected" : ""}>${esc(a.name)}</option>`).join("")}</select>${ccStep(r)}` : ""}
  ${isDone(r) ? "" : `<button class="btn red" id="dDone">Mark completed</button>`}${me.cc ? `<button class="btn danger" id="dDel">Delete request</button>` : ""}`;
  if (prev) el.querySelector("textarea").value = prev;
  if (keep && $("dSend")) { el.querySelector(".dd").open = keep.open; $("dSend").querySelectorAll("input:not(:disabled)").forEach((i) => (i.checked = keep.on.includes(i.dataset.a))); }
  const count = () => { if ($("ddCount")) $("ddCount").textContent = `(${$("dSend").querySelectorAll("input:checked").length} selected)`; };
  $("dSend")?.addEventListener("change", count); count();
  el.querySelectorAll("[data-v]").forEach((b) => (b.onclick = act(() => write(r, { verification: b.dataset.v,
    verificationNote: el.querySelector("textarea").value.trim() || deleteField(), verifiedBy: me.uid, verifiedAt: Date.now() }))));
  $("dDone")?.addEventListener("click", act(() => write(r, { status: "completed", responderName: deleteField(), responderLat: deleteField(), responderLon: deleteField() })));
  if (!me.cc) return;
  $("dBar").onchange = act((e) => write(r, { barangay: e.target.value || deleteField() }));
  if ($("dAssign")) $("dAssign").onchange = act((e) => { const a = admins.find((x) => x.id === e.target.value);
    return write(r, { assignedTo: a ? a.id : deleteField(), assignedName: a ? (a.displayName || a.email) : deleteField() }); });
  if ($("dDistBtn")) $("dDistBtn").onclick = act(() => { editing.delete(keyOf(r)); // union with what was already sent: nothing is ever taken back
    return write(r, sendFields(r, [...new Set([...(r.sentTo || []), ...[...$("dSend").querySelectorAll("input:checked")].map((i) => i.value)])])); });
  $("dChange")?.addEventListener("click", () => { editing.add(keyOf(r)); renderCase(); });
  $("dDel").onclick = act(async () => { if (confirm("Delete this request permanently?")) { await deleteDoc(doc(db, r.col, r.id)); selected = null; go("queue"); } });
}

function drawMarkers(list) {
  layer.clearLayers();
  for (const r of list.filter(hasLoc)) { const sel = selected === keyOf(r);
    L.circleMarker([r.latitude, r.longitude], { radius: sel ? 12 : r.kind === "sos" ? 9 : 7, color: "#fff", weight: sel ? 4 : 2, fillOpacity: 1, fillColor: colorOf(r) })
      .on("click", () => select(keyOf(r))).addTo(layer);
  } // the responding admin's position is not drawn here
}

// The sender's track and live position since this SOS was pressed (older points are earlier walks, not this case); a report keeps its filed spot
async function loadTrail(r) {
  trailLayer.clearLayers(); liveUnsub?.(); liveMarker = null;
  if (!r.userId || r.source || r.kind !== "sos") return;
  try {
    const s = await getDocs(query(collection(db, "location_history", r.userId, "points"), where("timestamp", ">=", r.timestamp || 0), orderBy("timestamp", "desc"), limit(200)));
    const pts = s.docs.map((d) => [d.data().latitude, d.data().longitude]).reverse();
    if (pts.length > 1) L.polyline(pts, { color: "#1f2fd0", weight: 4 }).addTo(trailLayer);
  } catch (e) { console.warn("trail", e.code); }
  liveUnsub = onSnapshot(doc(db, "live_locations", r.userId), (d) => {
    if (!d.exists() || d.data().timestamp < r.timestamp) return; const { latitude: la, longitude: lo } = d.data();
    if (liveMarker) liveMarker.setLatLng([la, lo]); else liveMarker = L.circleMarker([la, lo], { radius: 8, color: "#fff", fillColor: "#1565c0", fillOpacity: 1 }).bindTooltip("Live position").addTo(trailLayer);
  });
}

// ───────── completed reports ─────────
const doneList = () => allRows().filter(isDone).filter((r) => !$("doneDept").value || codeOf(r) === $("doneDept").value).sort((a, b) => b.timestamp - a.timestamp);
function renderDone() {
  const list = doneList(); $("doneCount").textContent = `${list.length} completed operation${list.length === 1 ? "" : "s"}`;
  $("doneList").innerHTML = list.map((r) => { const open = openDone.has(keyOf(r)); return `<div class="card done"><button data-k="${esc(keyOf(r))}"><span class="code">${esc(codeOf(r).slice(0, 4))}</span>
    <span class="t"><small><i class="dot green"></i> Completed</small><b>${esc(incident(r))} · ${esc(r.userName || "Unknown")}</b><small>${esc(r.address || "")}</small></span><small>${esc(new Date(r.timestamp).toLocaleDateString(undefined, { dateStyle: "long" }))}</small><span>${open ? "▴" : "▾"}</span></button>
    ${open ? `<div class="body"><div><span>User ID</span><p>${esc(r.userId || "—")}</p><span>Responding unit</span><p>${esc(r.responderName || (r.sentTo || []).join(", ") || r.label || "—")}</p><span>Date</span><p>${esc(new Date(r.timestamp).toLocaleString())}</p></div>
      <div><span>Summary</span><p>${esc(r.reason || r.description || "No details recorded.")}</p></div><div><span>Outcome</span><p>${esc(VERIFY[r.verification] || "Not verified")} ${esc(r.verificationNote || "")}</p></div></div>` : ""}</div>`; }).join("") || `<p class="muted">No completed reports yet.</p>`;
  $("doneList").querySelectorAll("button[data-k]").forEach((b) => (b.onclick = () => { openDone.has(b.dataset.k) ? openDone.delete(b.dataset.k) : openDone.add(b.dataset.k); renderDone(); }));
}
$("export").onclick = () => {
  const cell = (v) => { v = String(v ?? ""); if (/^[=+\-@]/.test(v)) v = "'" + v; return '"' + v.replace(/"/g, '""') + '"'; }; // a leading = + - @ would run as a formula in Excel
  const csv = [["Date", "Kind", "Incident", "Citizen", "Department", "Address", "Barangay", "Call-back", "Summary"], ...doneList().map((r) => [new Date(r.timestamp).toISOString(), r.kind, incident(r), r.userName, codeOf(r), r.address, barangayOf(r), VERIFY[r.verification] || "", r.reason || r.description])]
    .map((row) => row.map(cell).join(",")).join("\r\n");
  const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([csv], { type: "text/csv" })); a.download = "completed-reports.csv"; a.click(); URL.revokeObjectURL(a.href);
};

// ───────── Command Center: admins ─────────
function renderAdmins() {
  $("adminsT").innerHTML = `<tr><th>Name</th><th>Email</th><th>Status</th><th>Barangay</th><th></th></tr>` +
    admins.sort((a, b) => a.approved - b.approved).map((a) => `<tr><td>${esc(a.displayName || "—")}</td><td>${esc(a.email || "")}</td><td>${a.approved ? "Approved" : "Waiting"}</td>
    <td><select data-b="${esc(a.id)}"><option value="">None</option>${areas.map((x) => `<option ${a.barangay === x.name ? "selected" : ""}>${esc(x.name)}</option>`).join("")}</select></td>
    <td>${a.approved ? "" : `<button data-ok="${esc(a.id)}">Approve</button> `}<button class="danger" data-rm="${esc(a.id)}">Remove</button></td></tr>`).join("");
  $("adminsT").querySelectorAll("[data-ok]").forEach((b) => (b.onclick = act(() => updateDoc(doc(db, "admins", b.dataset.ok), { approved: true }))));
  $("adminsT").querySelectorAll("[data-rm]").forEach((b) => (b.onclick = act(() => confirm("Remove this admin?") && deleteDoc(doc(db, "admins", b.dataset.rm)))));
  $("adminsT").querySelectorAll("[data-b]").forEach((s) => (s.onchange = act(() => updateDoc(doc(db, "admins", s.dataset.b), { barangay: s.value || deleteField() }))));
}

// ───────── Command Center: stations (doc id = admin uid) ─────────
function renderStations() {
  $("stAdmin").innerHTML = admins.filter((a) => a.approved).map((a) => `<option value="${esc(a.id)}">${esc(a.displayName || a.email)}</option>`).join("");
  $("stationsT").innerHTML = `<tr><th>Name</th><th>Dept</th><th>Position</th><th>Admin</th><th>Barangay</th><th></th></tr>` +
    stations.map((s) => `<tr><td>${esc(s.name)}</td><td>${esc(s.department)}</td><td>${s.latitude}, ${s.longitude}</td><td>${esc(s.adminName || s.id.slice(0, 6))}</td><td>${esc(admins.find((a) => a.id === s.id)?.barangay || "—")}</td>
    <td><button class="danger" data-d="${esc(s.id)}">Delete</button></td></tr>`).join("");
  drawStationPins();
  $("stationsT").querySelectorAll("[data-d]").forEach((b) => (b.onclick = act(() => deleteDoc(doc(db, "barangay_stations", b.dataset.d)))));
}
// Pin map for the station position: a click sets latitude and longitude, typing them moves the pin
let stMap = null, stPin = null, stPins = null;
// Saved stations on the pin map, each labelled with its admin and barangay; the new-station pin is the blue marker
function drawStationPins() {
  if (!stMap) return;
  stPins.clearLayers();
  for (const s of stations) L.circleMarker([s.latitude, s.longitude], { radius: 8, color: "#fff", weight: 2, fillColor: "#d32f2f", fillOpacity: 1 })
    .bindTooltip(`${s.name}<br>${s.adminName || "No admin"}${admins.find((a) => a.id === s.id)?.barangay ? " · " + admins.find((a) => a.id === s.id).barangay : ""}`).addTo(stPins);
}
function setStPin(lat, lon, fly) {
  const f = $("stForm");
  if (stPin) stPin.setLatLng([lat, lon]); else stPin = L.marker([lat, lon]).addTo(stMap);
  if (fly) stMap.setView([lat, lon], Math.max(stMap.getZoom(), 16));
  f.latitude.value = +lat.toFixed(6); f.longitude.value = +lon.toFixed(6);
}
function openStMap() {
  if (!stMap) {
    stMap = L.map("stMap").setView([14.5547, 121.0244], 13);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19, attribution: "© OpenStreetMap contributors" }).addTo(stMap);
    stPins = L.layerGroup().addTo(stMap); drawStationPins();
    stMap.on("click", (e) => setStPin(e.latlng.lat, e.latlng.lng, false));
    for (const n of ["latitude", "longitude"]) $("stForm")[n].addEventListener("change", () => { const f = $("stForm"), la = parseFloat(f.latitude.value), lo = parseFloat(f.longitude.value); if (isFinite(la) && isFinite(lo)) setStPin(la, lo, true); });
    $("stForm").addEventListener("reset", () => setTimeout(() => { if (stPin) { stPin.remove(); stPin = null; } }));
  }
  paintBarangays();
  setTimeout(() => stMap.invalidateSize(), 0); // it was hidden while the other tabs showed
}
$("stEdit").onclick = () => { editBoxes = !editBoxes; $("stEdit").textContent = editBoxes ? "Done editing" : "Edit boxes"; $("stEdit").classList.toggle("on", editBoxes);
  for (const b of bPolys) editBoxes ? b.ms?.[1]?.dragging.enable() : b.ms?.[1]?.dragging.disable(); };
$("stForm").onsubmit = act(async (e) => {
  e.preventDefault(); const f = new FormData(e.target), a = admins.find((x) => x.id === f.get("adminId"));
  if (!a) return alert("Pick an approved admin first.");
  await setDoc(doc(db, "barangay_stations", a.id), { name: f.get("name").trim(), department: f.get("department").trim(), latitude: +f.get("latitude"), longitude: +f.get("longitude"),
    adminName: a.displayName || a.email || "", updatedAt: Date.now() });
  e.target.reset();
});

// ───────── SOS fallback numbers (a barangay admin edits only their own) ─────────
async function renderNumbers() {
  const s = await getDocs(collection(db, "barangay_numbers")), nums = Object.fromEntries(s.docs.map((d) => [d.id, d.data().number || ""]));
  const names = me.cc ? areas.map((a) => a.name) : [me.barangay].filter(Boolean);
  $("numbersT").innerHTML = `<tr><th>Barangay</th><th>Number</th><th></th></tr>` + names.map((n) =>
    `<tr><td>${esc(n)}</td><td><input data-n="${esc(n)}" value="${esc(nums[n] || "")}" maxlength="20"></td><td><button data-s="${esc(n)}">Save</button></td></tr>`).join("");
  $("numbersT").querySelectorAll("[data-s]").forEach((b) => (b.onclick = act(async () => {
    await setDoc(doc(db, "barangay_numbers", b.dataset.s), { number: $("numbersT").querySelector(`input[data-n="${CSS.escape(b.dataset.s)}"]`).value.trim() });
    b.textContent = "Saved ✓"; setTimeout(() => (b.textContent = "Save"), 1500);
  })));
}

// ───────── Command Center: users (CRUD on the profile documents) ─────────
const U_FIELDS = ["fullName", "email", "contact", "address", "bloodType", "allergies"];
function renderUsers() {
  const q = $("uSearch").value.trim().toLowerCase();
  const list = users.filter((u) => !q || [u.fullName, u.email, u.contact, u.phone].some((v) => String(v || "").toLowerCase().includes(q)))
    .sort((a, b) => String(a.fullName || "").localeCompare(String(b.fullName || "")));
  $("usersT").innerHTML = `<tr><th>Name</th><th>Email</th><th>Phone</th><th>Address</th><th></th></tr>` + list.map((u) => `<tr><td>${esc(u.fullName || "—")}<small>${esc(u.id)}</small></td><td>${esc(u.email || "")}</td>
    <td>${esc(u.contact || u.phone || "")}</td><td>${esc(u.address || "")}</td>
    <td><button class="btn" data-e="${esc(u.id)}">Edit</button> <button class="btn danger" data-d="${esc(u.id)}">Delete profile</button> <button class="btn" data-a="${esc(u.id)}" title="Needs a Cloud Function">Delete account</button></td></tr>`).join("");
  $("usersT").querySelectorAll("[data-e]").forEach((b) => (b.onclick = () => openUserForm(users.find((u) => u.id === b.dataset.e))));
  $("usersT").querySelectorAll("[data-d]").forEach((b) => (b.onclick = act(async () => {
    if (!confirm("Delete this profile? Their sign-in account stays.")) return;
    await deleteDoc(doc(db, "users", b.dataset.d));
  })));
  // Placeholder: removing the sign-in account itself needs the Firebase Admin SDK, i.e. a Cloud Function (Blaze plan); not built yet.
  $("usersT").querySelectorAll("[data-a]").forEach((b) => (b.onclick = () => alert("Not available yet.\n\nRemoving the sign-in account needs a Cloud Function, which is not set up. For now, delete the account in the Firebase console (Authentication → Users).")));
}
function openUserForm(u) {
  const f = $("uForm"); f.hidden = false; editUid = u ? u.id : null; f.reset();
  f.uid.value = u ? u.id : ""; f.uid.readOnly = !!u;
  for (const k of U_FIELDS) f[k].value = u?.[k] || "";
  f.fullName.focus();
}
$("uAdd").onclick = () => openUserForm(null);
$("uCancel").onclick = () => ($("uForm").hidden = true);
$("uSearch").oninput = renderUsers;
$("uForm").onsubmit = act(async (e) => {
  e.preventDefault(); const f = e.target, uid = f.uid.value.trim();
  const data = Object.fromEntries(U_FIELDS.map((k) => [k, f[k].value.trim()]).filter(([, v]) => v));
  if (data.contact) data.phone = data.contact; // the app keeps the number under both names
  if (editUid) await updateDoc(doc(db, "users", uid), data);
  else { if ((await getDoc(doc(db, "users", uid))).exists()) return alert("A profile with this uid already exists. Edit it from the list."); await setDoc(doc(db, "users", uid), data); }
  f.hidden = true;
});

// ───────── pull down to reload: touch drag, mouse drag, or a trackpad/wheel swipe up at the top of the page; a spinner follows, then the data reloads ─────────
(() => {
  const ind = document.createElement("div"); ind.id = "pull"; ind.innerHTML = '<div class="spin"></div>'; document.body.appendChild(ind);
  const LIMIT = 70; let y0 = null, d = 0, wheel = 0, idle, busy = false;
  const show = (px) => { ind.style.transform = `translate(-50%, ${Math.min(px, 90) - 60}px)`; ind.style.opacity = Math.min(px / LIMIT, 1); };
  const rest = () => { d = 0; wheel = 0; ind.style.opacity = 0; ind.style.transform = "translate(-50%, -60px)"; };
  // Reloads the data in place (no page reload, so the tab and the sign-in stay); the spinner holds for a second so it can be seen
  const go = async () => {
    if (busy) return; busy = true; wheel = 0; y0 = null;
    ind.style.opacity = 1; ind.style.transform = "translate(-50%, 24px)";
    try { await Promise.all([renderNumbers(), new Promise((r) => setTimeout(r, 1000))]); renderAll(); }
    catch (e) { console.warn("refresh", e); }
    finally { busy = false; rest(); }
  };
  const start = (e, y) => { y0 = !busy && scrollY === 0 && !$("app").hidden && !e.target.closest(".leaflet-container, input, textarea, select, button, a, table") ? y : null; d = 0; };
  const move = (y) => { if (busy || y0 == null) return; d = Math.max(0, y - y0); show(d); };
  const end = () => { if (y0 == null) return; y0 = null; d > LIMIT ? go() : rest(); };
  addEventListener("touchstart", (e) => start(e, e.touches[0].clientY), { passive: true });
  addEventListener("touchmove", (e) => move(e.touches[0].clientY), { passive: true });
  addEventListener("touchend", end);
  addEventListener("mousedown", (e) => e.button === 0 && start(e, e.clientY));
  addEventListener("mousemove", (e) => e.buttons === 1 && move(e.clientY));
  addEventListener("mouseup", end);
  addEventListener("wheel", (e) => { // two-finger swipe down on a trackpad, or wheel up, while already at the top
    if (busy || scrollY !== 0 || $("app").hidden || e.deltaY >= 0 || e.target.closest(".leaflet-container, .scroll, textarea, select")) return;
    wheel += -e.deltaY; show(wheel * 0.5); clearTimeout(idle);
    if (wheel * 0.5 > LIMIT) go(); else idle = setTimeout(rest, 250);
  }, { passive: true });
})();
