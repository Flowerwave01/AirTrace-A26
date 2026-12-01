/**
 * js/l2/materials.js —— 4 族程序化贴图（curtain / clad / roof / tank）
 *
 * 目标：把"丰富度"从几何搬到贴图 —— 立面不再需要窗片、栏杆这些无厚度杂片。
 *
 * 规格：
 *  - 1024²、RepeatWrapping、生成 mipmap、anisotropy = 8
 *  - 首尾无缝（所有图案用模运算 / 周期函数生成，图案周期整除 1024）
 *  - 自发光单独一张（亮窗占 5–8%）
 *  - UV 约定（与 main.js 一致）：
 *      竖直 v = yVis / 28   （1024px = 28m → 36.6 px/m，层高 3.5m = 128px）
 *      水平 u = 弧长 / 24   （1024px = 24m → 42.7 px/m）
 *    所以 0.6m 的线 ≈ 26px，**不存在 1px 细线**（避免闪烁）
 *  - 所有贴图用固定 seed 生成，可复现
 */

import { makeRng } from './rng.js';

const SIZE = 1024;
const PX_PER_M_H = 1024 / 24;   // 水平：42.67 px/m
const PX_PER_M_V = 1024 / 28;   // 竖直：36.57 px/m

function canvasOf(w = SIZE, h = SIZE) {
  const cv = document.createElement('canvas');
  cv.width = w; cv.height = h;
  return cv;
}

function toTexture(THREE, cv, aniso, srgb = true) {
  const t = new THREE.CanvasTexture(cv);
  t.wrapS = t.wrapT = THREE.RepeatWrapping;
  t.generateMipmaps = true;
  t.minFilter = THREE.LinearMipmapLinearFilter;
  t.magFilter = THREE.LinearFilter;
  t.anisotropy = aniso;
  if (srgb) t.colorSpace = THREE.SRGBColorSpace;
  t.needsUpdate = true;
  return t;
}

/* ---------------------------------------------------------------- curtain 幕墙 */
function curtain(THREE, aniso, rng) {
  const base = canvasOf(), em = canvasOf();
  const g = base.getContext('2d'), e = em.getContext('2d');
  g.fillStyle = '#789bc0'; g.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = '#000'; e.fillRect(0, 0, SIZE, SIZE);

  const cell = Math.round(3.0 * PX_PER_M_H);       // 3.0m 柱距 → 128px
  const floor = Math.round(3.5 * PX_PER_M_V);      // 3.5m 层高 → 128px
  const mull = Math.round(0.25 * PX_PER_M_H);      // 0.25m 竖梃 → ~11px（≥10px，不是细线）

  // 玻璃格
  for (let y = 0; y < SIZE; y += floor) {
    for (let x = 0; x < SIZE; x += cell) {
      const v = 0.35 + rng.next() * 0.65;
      // 玻璃格：更饱和的蓝，明暗跨度更大（对比度）
      g.fillStyle = `rgba(${Math.round(58 * v + 46)},${Math.round(73 * v + 63)},${Math.round(86 * v + 85)},1)`;
      g.fillRect(x + mull, y + mull, cell - mull * 2, floor - mull * 2);
      // 玻璃高光（斜向渐变，低成本）
      const grd = g.createLinearGradient(x, y, x + cell, y + floor);
      grd.addColorStop(0, 'rgba(150,205,255,0.10)');
      grd.addColorStop(0.5, 'rgba(70,120,180,0.03)');
      grd.addColorStop(1, 'rgba(10,24,40,0.16)');
      g.fillStyle = grd;
      g.fillRect(x + mull, y + mull, cell - mull * 2, floor - mull * 2);
    }
  }
  // 竖梃 + 楼层横梁
  g.fillStyle = '#547394';
  for (let x = 0; x < SIZE; x += cell) g.fillRect(x, 0, mull, SIZE);
  g.fillStyle = '#4c6b8c';
  for (let y = 0; y < SIZE; y += floor) g.fillRect(0, y, SIZE, Math.round(0.18 * PX_PER_M_V));

  // 自发光底：整面微光（立面自身颜色压暗）＋ 5–8% 亮窗
  // Only actual windows emit light; solid walls retain directional shading.
  e.fillStyle = '#000000'; e.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = 'rgba(0,0,0,0.18)'; e.fillRect(0, 0, SIZE, SIZE);
  for (let y = 0; y < SIZE; y += floor) {
    for (let x = 0; x < SIZE; x += cell) {
      const r = rng.next();
      if (r > 0.985) {
        const warm = r > 0.994;
        e.fillStyle = warm ? 'rgba(255,214,150,0.95)' : 'rgba(150,220,255,0.9)';
        e.fillRect(x + mull + 2, y + mull + 2, cell - mull * 2 - 4, floor - mull * 2 - 4);
      }
    }
  }
  return {
    map: toTexture(THREE, base, aniso),
    emissiveMap: toTexture(THREE, em, aniso),
  };
}

/* ---------------------------------------------------------------- clad 瓦楞板 */
function clad(THREE, aniso, rng) {
  const base = canvasOf(), em = canvasOf();
  const g = base.getContext('2d'), e = em.getContext('2d');
  g.fillStyle = '#7695b6'; g.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = '#000'; e.fillRect(0, 0, SIZE, SIZE);

  const rib = Math.round(1.0 * PX_PER_M_H);        // 1m 一个瓦楞 → 43px
  // 竖向瓦楞：明暗条带（宽度 ≥10px，不产生 1px 摩尔纹）
  for (let x = 0; x < SIZE; x += rib) {
    const grd = g.createLinearGradient(x, 0, x + rib, 0);
    grd.addColorStop(0.00, 'rgba(0,0,0,0.10)');
    grd.addColorStop(0.35, 'rgba(120,160,190,0.10)');
    grd.addColorStop(0.62, 'rgba(160,195,220,0.16)');
    grd.addColorStop(1.00, 'rgba(0,0,0,0.12)');
    g.fillStyle = grd;
    g.fillRect(x, 0, rib, SIZE);
  }
  // 横向板缝（3m）
  const seam = Math.round(3.0 * PX_PER_M_V);
  g.fillStyle = 'rgba(28,48,70,0.18)';
  for (let y = 0; y < SIZE; y += seam) g.fillRect(0, y, SIZE, Math.round(0.12 * PX_PER_M_V));
  g.fillStyle = 'rgba(150,180,200,0.10)';
  for (let y = 0; y < SIZE; y += seam) g.fillRect(0, y + 4, SIZE, 3);

  // 少量污渍/锈痕（竖直方向）
  for (let i = 0; i < 26; i++) {
    const x = Math.floor(rng.next() * SIZE);
    const w = Math.round(0.15 * PX_PER_M_H + rng.next() * 0.3 * PX_PER_M_H);
    const y0 = Math.floor(rng.next() * SIZE);
    const h = Math.round(rng.next() * 260 + 60);
    const grd = g.createLinearGradient(0, y0, 0, y0 + h);
    grd.addColorStop(0, 'rgba(70,50,35,0.16)');
    grd.addColorStop(1, 'rgba(70,50,35,0)');
    g.fillStyle = grd;
    g.fillRect(x, y0, w, h);
  }
  // 自发光底：整面微光 ＋ 少量高棚灯
  // Only actual windows emit light; solid walls retain directional shading.
  e.fillStyle = '#000000'; e.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = 'rgba(0,0,0,0.25)'; e.fillRect(0, 0, SIZE, SIZE);
  for (let i = 0; i < 2; i++) {
    const x = Math.floor(rng.next() * SIZE);
    const y = Math.floor(rng.next() * SIZE);
    e.fillStyle = 'rgba(190,225,255,0.55)';
    e.fillRect(x, y, Math.round(0.9 * PX_PER_M_H), Math.round(0.25 * PX_PER_M_V));
  }
  return {
    map: toTexture(THREE, base, aniso),
    emissiveMap: toTexture(THREE, em, aniso),
  };
}

/* ---------------------------------------------------------------- roof 屋面 */
function roof(THREE, aniso, rng) {
  const base = canvasOf(), em = canvasOf();
  const g = base.getContext('2d'), e = em.getContext('2d');
  g.fillStyle = '#7394b4'; g.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = '#000'; e.fillRect(0, 0, SIZE, SIZE);

  // 碎石/防水卷材颗粒
  for (let i = 0; i < 26000; i++) {
    const x = rng.next() * SIZE, y = rng.next() * SIZE;
    const l = 26 + rng.next() * 40;
    g.fillStyle = `rgba(${l},${l + 6},${l + 14},${0.18 + rng.next() * 0.3})`;
    const s = 1.5 + rng.next() * 2.5;
    g.fillRect(x, y, s, s);
  }
  // 分仓缝（6m 一道，宽 ≥ 0.2m）
  const cell = Math.round(6.0 * PX_PER_M_H);
  g.fillStyle = 'rgba(25,45,66,0.24)';
  for (let x = 0; x < SIZE; x += cell) g.fillRect(x, 0, Math.round(0.2 * PX_PER_M_H), SIZE);
  for (let y = 0; y < SIZE; y += cell) g.fillRect(0, y, SIZE, Math.round(0.2 * PX_PER_M_H));

  // 自发光底：整面微光 ＋ 采光带
  // Only actual windows emit light; solid walls retain directional shading.
  e.fillStyle = '#000000'; e.fillRect(0, 0, SIZE, SIZE);
  e.fillStyle = 'rgba(0,0,0,0.32)'; e.fillRect(0, 0, SIZE, SIZE);
  for (let i = 0; i < 3; i++) {
    const x = Math.round(rng.next() * (SIZE - 200));
    const y = Math.round(rng.next() * (SIZE - 64));
    const w = Math.round(2.5 * PX_PER_M_H), h = Math.round(1.2 * PX_PER_M_H);
    e.fillStyle = 'rgba(150,210,255,0.75)';
    e.fillRect(x, y, w, h);
    g.fillStyle = 'rgba(120,170,210,0.35)';
    g.fillRect(x, y, w, h);
  }
  return {
    map: toTexture(THREE, base, aniso),
    emissiveMap: toTexture(THREE, em, aniso),
  };
}

/* ---------------------------------------------------------------- tank 罐体 */
function tank(THREE, aniso, rng) {
  const base = canvasOf();
  const g = base.getContext('2d');
  g.fillStyle = '#86a4b7'; g.fillRect(0, 0, SIZE, SIZE);

  // 竖向壁板（2m 一块）
  const plate = Math.round(2.0 * PX_PER_M_H);
  for (let x = 0; x < SIZE; x += plate) {
    const grd = g.createLinearGradient(x, 0, x + plate, 0);
    grd.addColorStop(0, 'rgba(0,0,0,0.22)');
    grd.addColorStop(0.5, 'rgba(170,195,215,0.10)');
    grd.addColorStop(1, 'rgba(0,0,0,0.24)');
    g.fillStyle = grd;
    g.fillRect(x, 0, plate, SIZE);
  }
  // 环向焊缝（4m）
  const band = Math.round(4.0 * PX_PER_M_V);
  for (let y = 0; y < SIZE; y += band) {
    g.fillStyle = 'rgba(10,16,22,0.5)';
    g.fillRect(0, y, SIZE, Math.round(0.12 * PX_PER_M_V));
    g.fillStyle = 'rgba(190,210,225,0.08)';
    g.fillRect(0, y + 4, SIZE, 3);
  }
  // 锈痕
  for (let i = 0; i < 30; i++) {
    const x = rng.next() * SIZE;
    const y = rng.next() * SIZE;
    const w = 6 + rng.next() * 14;
    const h = 60 + rng.next() * 240;
    const grd = g.createLinearGradient(0, y, 0, y + h);
    grd.addColorStop(0, 'rgba(90,60,40,0.22)');
    grd.addColorStop(1, 'rgba(90,60,40,0)');
    g.fillStyle = grd;
    g.fillRect(x, y, w, h);
  }
  return { map: toTexture(THREE, base, aniso) };
}

/**
 * 生成 4 族材质 × 3 个色调变体。
 * 返回 { curtain:[3], clad:[3], roof, tank }，全部 vertexColors 打开。
 *
 * 色调参考 hightopo 城市 demo 的观感：**冷灰蓝为主、少量青绿点缀**，
 * 自发光不再纯白而是带色温，整体更"沉"、不刺眼；三档变体让相邻楼有细微差别。
 */
export function makeMaterials(THREE, renderer) {
  const maxA = renderer?.capabilities?.getMaxAnisotropy?.() ?? 8;
  const aniso = Math.min(8, maxA);
  const rng = makeRng(20261101);

  const c = curtain(THREE, aniso, rng);
  const k = clad(THREE, aniso, rng);
  const r = roof(THREE, aniso, rng);
  const t = tank(THREE, aniso, rng);

  // 三档色温：冷钢蓝 / 青绿 / 石板灰（差异控制在肉眼可辨但不跳）
  const TINTS = [0xa8c3ec, 0x94c1da, 0xb6c6e0];

  const curtainMats = TINTS.map((hex, i) => new THREE.MeshStandardMaterial({
    map: c.map, emissiveMap: c.emissiveMap,
    emissive: new THREE.Color(hex), emissiveIntensity: 0.38,
    roughness: 0.48, metalness: 0.32, vertexColors: true,
  }));
  const cladMats = TINTS.map((hex, i) => new THREE.MeshStandardMaterial({
    map: k.map, emissiveMap: k.emissiveMap,
    emissive: new THREE.Color(hex), emissiveIntensity: 0.18,
    roughness: 0.76, metalness: 0.18, vertexColors: true,
  }));
  const roofMat = new THREE.MeshStandardMaterial({
    map: r.map, emissiveMap: r.emissiveMap,
    emissive: new THREE.Color(0xa9b6c6), emissiveIntensity: 0.12,
    roughness: 0.82, metalness: 0.12, vertexColors: true,
  });
  const tankMat = new THREE.MeshStandardMaterial({
    map: t.map,
    roughness: 0.48, metalness: 0.36, vertexColors: true,
  });

  return { curtain: curtainMats, clad: cladMats, roof: roofMat, tank: tankMat, tints: TINTS, aniso, pxPerM: { h: PX_PER_M_H, v: PX_PER_M_V } };
}
