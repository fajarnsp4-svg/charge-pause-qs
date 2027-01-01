/* WebUI modul KernelSU: Bypass charging (charge_enable).
   Memakai bridge `ksu` (ksu.exec) agar jalan tanpa internet. */

const MODULE_FALLBACK = 'charge_pause';
const GRAPH_MAX = 60;            // 60 titik × 2 detik = 2 menit history
const GRAPH_MIN_SCALE = 50;      // jangan sampai +40 mA jadi garis datar
const graphHistory = [];         // { v: mA }, titik terbaru di elemen terakhir
const AUTO_STATE = '/data/adb/modules/charge_pause/state/autorefresh';
const OVERLAY_STATE = '/data/adb/modules/charge_pause/state/overlay_enabled';
const GRAPH_STATE = '/data/adb/modules/charge_pause/state/graph_history';
const OVERLAY_HISTORY = '/data/adb/modules/charge_pause/state/overlay_history';
const OVERLAY_SERVICE = 'com.opencode.charge_pause_qs/.BatteryOverlayService';

let callbackCounter = 0;
let autoTimer = null;
let running = false;
let screenWakeLock = null;

function ksuExec(command) {
  return new Promise((resolve, reject) => {
    if (typeof ksu === 'undefined' || typeof ksu.exec !== 'function') {
      reject(new Error('Bridge KernelSU tidak tersedia. Buka WebUI dari Manager KernelSU.'));
      return;
    }

    const callbackName = '__cp_cb_' + Date.now() + '_' + (callbackCounter++);
    window[callbackName] = (errno, stdout, stderr) => {
      delete window[callbackName];
      resolve({
        errno: typeof errno === 'number' ? errno : -1,
        stdout: stdout || '',
        stderr: stderr || ''
      });
    };

    try {
      ksu.exec(command, '{}', callbackName);
    } catch (e) {
      delete window[callbackName];
      reject(e);
    }
  });
}

function moduleId() {
  try {
    if (typeof ksu !== 'undefined' && typeof ksu.moduleInfo === 'function') {
      const info = ksu.moduleInfo();
      let id = info;
      if (info && typeof info === 'object') id = info.id;
      else if (typeof info === 'string') {
        try { id = JSON.parse(info).id || info; } catch (_) { /* string biasa */ }
      }
      if (typeof id === 'string' && /^[A-Za-z0-9_.-]+$/.test(id)) return id;
    }
  } catch (_) { /* pakai fallback */ }
  return MODULE_FALLBACK;
}

function parseOutput(stdout) {
  const data = {};
  for (const line of stdout.split(/\r?\n/)) {
    const m = line.match(/^([A-Za-z0-9_]+)=(.*)$/);
    if (m) data[m[1]] = m[2].trim();
  }
  return data;
}

function setText(id, value) {
  const el = document.getElementById(id);
  if (el) el.textContent = value;
}

function setNodeText(id, label, value) {
  const el = document.getElementById(id);
  if (!el) return;
  const text = label + ': ' + (value || '—');
  el.textContent = text;
  el.title = text; // teks lengkap tetap bisa dilihat kalau terpotong
}

function showError(message) {
  const el = document.getElementById('error');
  if (!el) return;
  el.hidden = !message;
  el.textContent = message || '';
}

/* ---------- Menjaga layar tetap menyala selama WebUI terbuka ---------- */

async function acquireWakeLock() {
  if (screenWakeLock) return;
  if (!navigator.wakeLock || typeof navigator.wakeLock.request !== 'function') return;
  try {
    const lock = await navigator.wakeLock.request('screen');
    screenWakeLock = lock;
    lock.addEventListener('release', () => {
      if (screenWakeLock === lock) screenWakeLock = null;
    });
  } catch (_) {
    // WebView tertentu bisa menolak; jangan mengganggu tampilan WebUI.
  }
}

function releaseWakeLock() {
  if (!screenWakeLock) return;
  try {
    Promise.resolve(screenWakeLock.release()).catch(() => {});
  } catch (_) { /* sudah terlepas */ }
  screenWakeLock = null;
}

/* ---------- State bertahan walau WebUI dibuka ulang lewat shortcut ---------- */

function saveAutoState(on) {
  ksuExec(
    `mkdir -p /data/adb/modules/charge_pause/state && echo ${on ? 1 : 0} > ${AUTO_STATE}`
  ).catch(() => {});
}

function saveOverlayState(on) {
  return ksuExec(
    `mkdir -p /data/adb/modules/charge_pause/state && echo ${on ? 1 : 0} > ${OVERLAY_STATE}`
  ).catch(() => {});
}

async function loadOverlayState() {
  try {
    const { stdout } = await ksuExec(`cat ${OVERLAY_STATE} 2>/dev/null`);
    return String(stdout).trim() === '1';
  } catch (_) {
    return false;
  }
}

async function resetOverlayHistory() {
  try {
    await ksuExec(
      `mkdir -p /data/adb/modules/charge_pause/state && : > ${OVERLAY_HISTORY}`
    );
  } catch (_) { /* abaikan */ }
}

// Overlay hidup di APK QS tile, tapi start/stop-nya dikendalikan checkbox "overlay".
function controlOverlay(on) {
  const action = on ? 'start-foreground-service' : 'stop-service';
  ksuExec(`am ${action} -n ${OVERLAY_SERVICE} >/dev/null 2>&1`).catch(() => {});
}

async function loadAutoState() {
  try {
    const { stdout } = await ksuExec(`cat ${AUTO_STATE} 2>/dev/null`);
    return String(stdout).trim() === '1';
  } catch (_) {
    return false;
  }
}

function saveGraphPoint(v) {
  ksuExec(
    `echo ${Math.round(v)} >> ${GRAPH_STATE} 2>/dev/null; ` +
    `tail -n ${GRAPH_MAX} ${GRAPH_STATE} > ${GRAPH_STATE}.tmp 2>/dev/null && ` +
    `mv ${GRAPH_STATE}.tmp ${GRAPH_STATE} 2>/dev/null`
  ).catch(() => {});
}

async function loadGraphHistory() {
  try {
    const { stdout } = await ksuExec(`tail -n ${GRAPH_MAX} ${GRAPH_STATE} 2>/dev/null`);
    for (const line of stdout.split(/\r?\n/)) {
      const s = line.trim();
      const v = Number(s);
      if (s !== '' && Number.isFinite(v)) graphHistory.push({ v });
    }
    drawGraph();
  } catch (_) { /* abaikan kalau file belum ada */ }
}

// Dipanggil saat checkbox dicentang: mulai grafik dari nol lagi.
async function resetGraph() {
  graphHistory.length = 0;
  drawGraph();
  try {
    await ksuExec(`mkdir -p /data/adb/modules/charge_pause/state && : > ${GRAPH_STATE}`);
  } catch (_) { /* abaikan */ }
}

function num(v) {
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
}

function fmtMa(n, withPlus = true) {
  const v = Math.round(n);
  return (withPlus && v > 0 ? '+' : '') + v + ' mA';
}

function fmtVolt(mv) {
  const v = num(mv) / 1000;
  return v >= 1 ? v.toFixed(3) + ' V' : '—';
}

function fmtWatt(w) {
  if (!Number.isFinite(w)) return '—';
  return w.toFixed(2) + ' W';
}

// battery/temp = persepuluh °C; ADC PMIC = millidegree °C.
function fmtTempBat(v) {
  const n = num(v);
  return n ? '(' + (n / 10).toFixed(1) + '°C)' : '';
}

function fmtTempPmic(v) {
  const n = num(v);
  return n ? '(' + (n / 1000).toFixed(1) + '°C)' : '';
}

/* ---------- Grafik arus baterai ---------- */

function niceCeil(v) {
  if (!(v > 0)) return GRAPH_MIN_SCALE;
  const base = Math.pow(10, Math.floor(Math.log10(v)));
  const n = v / base;
  const mults = [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10];
  for (const m of mults) if (n <= m) return m * base;
  return 10 * base;
}

/*
 * Skala mengikuti arus TERBARU, bukan puncak lama di seluruh history.
 * Titik lama diberi bobot menurun (0.75 per tick = 2 detik), jadi setelah
 * spike 1500 mA lewat, batas grafik turun bertahap ke ±50 mA dan titik
 * kecil seperti +39 / -40 mA kembali terlihat.
 */
function targetScale() {
  let maxAbs = GRAPH_MIN_SCALE;
  const n = graphHistory.length;
  for (let i = 0; i < n; i++) {
    const age = n - 1 - i;                     // 0 = titik paling baru
    const weight = Math.pow(0.75, age);
    const a = Math.abs(graphHistory[i].v) * weight;
    if (a > maxAbs) maxAbs = a;
  }
  return niceCeil(maxAbs);
}

function drawGraph() {
  const canvas = document.getElementById('graph');
  if (!canvas || typeof canvas.getContext !== 'function') return;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  const dpr = window.devicePixelRatio || 1;
  const w = canvas.clientWidth || 560;
  const h = canvas.clientHeight || 104;
  const bw = Math.max(1, Math.round(w * dpr));
  const bh = Math.max(1, Math.round(h * dpr));
  if (canvas.width !== bw || canvas.height !== bh) {
    canvas.width = bw;
    canvas.height = bh;
  }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, w, h);

  const padL = 38, padR = 8, padT = 10, padB = 10;
  const pw = Math.max(1, w - padL - padR);
  const ph = Math.max(1, h - padT - padB);
  const mid = padT + ph / 2;

  const top = targetScale();
  const yOf = (v) => mid - (v / top) * (ph / 2);
  const xOf = (i) => padL + pw - ((graphHistory.length - 1 - i) * pw / (GRAPH_MAX - 1));

  // Grid: batas atas/bawah putus-putus, garis nol solid.
  ctx.lineWidth = 1;
  ctx.strokeStyle = 'rgba(154,161,177,0.22)';
  ctx.setLineDash([4, 4]);
  for (const val of [top, -top]) {
    const y = yOf(val);
    ctx.beginPath();
    ctx.moveTo(padL, y);
    ctx.lineTo(w - padR, y);
    ctx.stroke();
  }
  ctx.setLineDash([]);
  ctx.strokeStyle = 'rgba(154,161,177,0.45)';
  ctx.beginPath();
  ctx.moveTo(padL, mid);
  ctx.lineTo(w - padR, mid);
  ctx.stroke();

  ctx.fillStyle = 'rgba(154,161,177,0.85)';
  ctx.font = '10px system-ui, sans-serif';
  ctx.textAlign = 'left';
  ctx.textBaseline = 'middle';
  ctx.fillText('+' + Math.round(top), 2, yOf(top));
  ctx.fillText('0', 2, mid);
  ctx.fillText('−' + Math.round(top), 2, yOf(-top));

  if (!graphHistory.length) return;

  // Tiap segmen diwarnai sesuai tanda: hijau = isi baterai, merah = suplai.
  for (let i = 1; i < graphHistory.length; i++) {
    const a = graphHistory[i - 1], b = graphHistory[i];
    const x1 = xOf(i - 1), x2 = xOf(i);
    const y1 = yOf(a.v), y2 = yOf(b.v);
    const pos = b.v >= 0;

    ctx.fillStyle = pos ? 'rgba(74,222,128,0.12)' : 'rgba(248,113,113,0.12)';
    ctx.beginPath();
    ctx.moveTo(x1, mid);
    ctx.lineTo(x1, y1);
    ctx.lineTo(x2, y2);
    ctx.lineTo(x2, mid);
    ctx.closePath();
    ctx.fill();

    ctx.strokeStyle = pos ? '#4ade80' : '#f87171';
    ctx.lineWidth = 2;
    ctx.lineJoin = 'round';
    ctx.beginPath();
    ctx.moveTo(x1, y1);
    ctx.lineTo(x2, y2);
    ctx.stroke();
  }

  const last = graphHistory[graphHistory.length - 1];
  const lx = xOf(graphHistory.length - 1), ly = yOf(last.v);
  ctx.fillStyle = last.v >= 0 ? '#4ade80' : '#f87171';
  ctx.beginPath();
  ctx.arc(lx, ly, 3.2, 0, Math.PI * 2);
  ctx.fill();
  ctx.strokeStyle = '#0f1115';
  ctx.lineWidth = 1.5;
  ctx.stroke();
}

function pushGraph(value) {
  graphHistory.push({ v: value });
  if (graphHistory.length > GRAPH_MAX) graphHistory.shift();
  drawGraph();
  saveGraphPoint(value);
}

/*
 * control.sh melaporkan arus baterai MENTAH:
 *   + = arus KELUAR baterai (baterai menyuap sistem)
 *   - = arus MASUK baterai (baterai sedang diisi)
 * WebUI membalik tandanya supaya lebih intuitif:
 *   + = mengisi baterai
 *   - = baterai menyuap sistem
 *
 * Saat jeda aktif, noise/transien ≤20 mA dianggap 0 supaya tidak muncul
 * angka -12/-16 mA yang sebenarnya cuma lag fuel gauge saat arus USB berubah.
 * Mode charging normal (paused=0) tetap memakai angka mentah.
 */
function batRawMa(d) {
  const raw = num(d.bat_ma);
  if (String(d.paused) === '1' && Math.abs(raw) <= 20) return 0;
  return raw;
}

function batUiMa(d) {
  return -batRawMa(d);
}

/*
 * Sumber eksternal sekarang dipilih modul (ext_*): USB / Wireless / UCSI.
 * Fallback untuk WebUI yang masih dipasangi control.sh lama tetap ada.
 * catatan: v2.53 mengambil V USB dari cp_master/vusb (12 mV saat wireless),
 * sehingga watt dan arus sistem jadi nol. v2.54 memakai voltage_now dari
 * power supply yang benar-benar aktif.
 */
function extInfo(d) {
  const modern = d.ext_online !== undefined;
  const v = modern ? num(d.ext_v_mv) : num(d.vusb_mv);
  const i = modern ? num(d.ext_i_ma) : num(d.usb_ma);
  const online = modern ? String(d.ext_online) === '1' : String(d.usb_online) === '1';
  const valid = online && v >= 3000 && i > 0;
  let label = '';
  if (modern) label = d.ext_label || (online ? 'External' : '');
  else if (online) label = d.usb_type || 'USB';
  return { v, i, online, valid, label };
}

/*
 * Arus ke sistem = neraca daya lintas tegangan:
 *   P_ext = Vext * Iext
 *   P_bat = Vbaterai * Ibat_keluar  (+ saat baterai menyuap, - saat diisi)
 *   I_sistem = (P_ext + P_bat) / Vsys
 */
function sysMa(d) {
  const ext = extInfo(d);
  const ibatKeluar = batRawMa(d);
  const vbat = num(d.vbat_mv) / 1000;
  // Pakai rail sistem asli (VPH_PWR dari ADC PMIC), bukan VBUS/CP.
  let vsys = num(d.vsys_mv) / 1000;
  if (!vsys) vsys = num(d.vbus_mv) / 1000;
  if (!vsys) vsys = ext.v / 1000;

  // Tanpa sumber eksternal yang valid, sistem murni disuap baterai.
  if (!ext.valid || vsys < 3 || !vbat) return ibatKeluar;

  return ((ext.v / 1000) * ext.i + vbat * ibatKeluar) / vsys; // mA
}

function render(d) {
  const paused = String(d.paused) === '1';
  const card = document.getElementById('card');
  if (card) card.classList.toggle('paused', paused);

  setText('state', paused ? 'Jeda aktif' : 'Charging normal');
  setText('batpct', d.bat_capacity ? '- ' + d.bat_capacity + '%' : '—');

  const bat = batUiMa(d);
  const sys = sysMa(d);
  const ext = extInfo(d);

  // Daya di dua domain tegangan berbeda: eksternal ~6-18 V vs baterai ~3,7 V.
  // v(V) * i(mA) = mW, dibagi 1000 jadi W.
  const vusbV = ext.v / 1000;
  const vbatV = num(d.vbat_mv) / 1000;
  const pUsbW = ext.valid ? (vusbV * ext.i) / 1000 : null;
  const pBatW = vbatV ? (vbatV * bat) / 1000 : null;

  setNodeText('ce', 'CE', d.ce);
  setNodeText(
    'qc',
    'QC',
    (d.qc ? d.qc + ' · ' : '') + (d.charge_type || '') +
      (ext.label === 'Wireless' ? ' · WL' : '')
  );

  setText('iusb', fmtMa(ext.i));
  setText('isys', fmtMa(sys));
  setText('ibat', fmtMa(bat));
  setText('vusb', ext.online ? fmtVolt(ext.v) : '—');
  setText('usbtype', ext.label ? '(' + ext.label + ')' : '');
  setText('vbus', ext.online ? fmtVolt(d.vsys_mv || d.vbus_mv) : '—');
  setText('vbat', fmtVolt(d.vbat_mv));
  setText('tempbat', fmtTempBat(d.temp_bat));
  setText('temppmic', fmtTempPmic(d.temp_pmic));

  setText('pusb', pUsbW === null ? '' : '(' + fmtWatt(pUsbW) + ')');
  setText('pbat', pBatW === null ? '' : '(' + fmtWatt(pBatW) + ')');

  // Daya sistem = neraca daya eksternal - daya yang masuk baterai.
  // (pBatW negatif saat baterai menyuap, jadi penjumlahannya otomatis.)
  const pSysW = (pUsbW || 0) - (pBatW || 0);
  setText(
    'psys',
    pUsbW === null && pBatW === null ? '' : '(' + fmtWatt(pSysW) + ')'
  );

  const hp = d.health_pct;
  setText('health', hp && hp !== '—' ? hp + '%' : '—');
  setText(
    'healthmeta',
    `${d.health_full_mah || '—'} / ${d.health_design_mah || '—'} mAh\n` +
    `${d.health_cycles || '—'} siklus · ${d.health || '—'}`
  );

  const batEl = document.getElementById('ibat');
  if (batEl) {
    batEl.classList.toggle('charging', bat > 0);
    batEl.classList.toggle('supplying', bat < 0);
  }

  showError(d.error || '');
}

async function run(action) {
  if (running) return;
  running = true;

  showError('');

  try {
    const id = moduleId();
    const cmd = `sh /data/adb/modules/${id}/scripts/control.sh ${action}`;
    const { stdout, stderr } = await ksuExec(cmd);

    if (!stdout.trim()) throw new Error(stderr || 'Tidak ada output dari control.sh');
    const d = parseOutput(stdout);

    render(d);
    // History grafik hanya bertambah dari tick auto-refresh 2 detik.
    // Pemeriksaan autoTimer dilakukan di sini supaya uncheck di tengah
    // request yang sedang berjalan langsung menghentikan grafik.
    if (action === 'status' && autoTimer !== null) pushGraph(batUiMa(d));
    if (String(d.available) !== '1') return;
  } catch (e) {
    showError('Gagal: ' + (e && e.message ? e.message : String(e)));
    if (action !== 'status') {
      running = false;
      await run('status');
      return;
    }
  } finally {
    running = false;
  }
}

function setAutoRefresh(enabled) {
  if (autoTimer) {
    clearInterval(autoTimer);
    autoTimer = null;
  }
  if (enabled) {
    // Pasang timer dulu agar status langsung ikut terekam sebagai titik pertama.
    autoTimer = setInterval(() => run('status'), 2000);
    run('status');
  }
  // Saat dimatikan grafik cukup dibekukan pada titik terakhir, tidak dihapus.
}

document.addEventListener('DOMContentLoaded', () => {
  const auto = document.getElementById('autorefresh');
  const overlayEl = document.getElementById('overlay');

  if (auto) {
    auto.addEventListener('change', async () => {
      // Reset dulu sebelum timer dipasang, supaya titik pertama dari
      // status berikutnya menjadi titik 0 grafik yang baru.
      if (auto.checked) await resetGraph();
      saveAutoState(auto.checked);
      setAutoRefresh(auto.checked);
    });
  }

  if (overlayEl) {
    overlayEl.addEventListener('change', async () => {
      await saveOverlayState(overlayEl.checked);
      if (overlayEl.checked) await resetOverlayHistory();
      controlOverlay(overlayEl.checked);
    });
  }

  window.addEventListener('resize', drawGraph);

  // Wake lock dilepas otomatis oleh browser saat halaman tersembunyi,
  // jadi diminta lagi setiap kali WebUI kembali terlihat/fokus.
  acquireWakeLock();
  window.addEventListener('focus', acquireWakeLock);
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') acquireWakeLock();
    else releaseWakeLock();
  });
  window.addEventListener('pagehide', releaseWakeLock);

  // Pulihkan state dari file: shortcut KSU membuat WebView baru, jadi
  // checkbox dan history tidak boleh bergantung pada memori halaman.
  (async () => {
    await loadGraphHistory();
    const [autoOn, overlayOn] = await Promise.all([
      loadAutoState(),
      loadOverlayState()
    ]);
    if (auto) auto.checked = autoOn;
    if (overlayEl) overlayEl.checked = overlayOn;
    controlOverlay(overlayOn);
    if (autoOn) setAutoRefresh(true);
    else run('status');
  })();
});
