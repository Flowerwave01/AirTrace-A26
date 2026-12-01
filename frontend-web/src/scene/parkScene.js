import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { EffectComposer } from 'three/addons/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/addons/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/addons/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/addons/postprocessing/OutputPass.js';
import { SMAAPass } from 'three/addons/postprocessing/SMAAPass.js';
import PARK from './data/park.js';
import { makeRng } from './l2/rng.js';
import { build as buildRoadsL2 } from './l2/roads.js';
import { build as buildBuildingsL2 } from './l2/buildings.js';
import { build as buildEquipmentL2 } from './l2/equipment.js';
import { build as buildEnvL2 } from './l2/env.js';
import { makeMaterials } from './l2/materials.js';
import { buildIndustrialDetails } from './l2/industrial-details.js';
import { createBuildingHeights } from './l2/building-heights.js';

/** Adapted from the standalone ChemicalIndustrialPark-3D scene (Three r186).
 * No original HUD, random business events, demo measurements or global listeners. */
export function createParkScene(container,options){
/* ============================================================
   HT CITY —— 用 Three.js 复刻图扑「数字孪生城市」演示的视觉与交互
   要素：深蓝体块城市 / 发光路网 / 红色告警穹顶 / 地标塔 / 监测信标
   ============================================================ */


const _qs = new URLSearchParams('detail=med');

/* ---------------------------------------------------------------- 配置（数据驱动 + 程序化兜底） */
const META = PARK?.meta ?? {};
const EXT = META.extent ?? { minX: -442, maxX: 442, minZ: -340, maxZ: 340, w: 884, d: 680, cx: 0, cz: 0 };
const PARK_OK = Array.isArray(PARK?.buildings) && PARK.buildings.length > 0;
const BUILDING_HEIGHTS = createBuildingHeights(PARK?.buildings ?? []);
const displayHeight = b => BUILDING_HEIGHTS.heights.get(b) ?? Math.max(2, b.hVis ?? b.h);
const FIT_RADIUS = 0.5 * Math.max(EXT.w, EXT.d) * 1.35;
// 信标按园区尺度放大（楼体抬高后必须压过楼顶，否则标记会被埋进楼里）
const BEACON_SCALE = PARK_OK ? Math.max(1, FIT_RADIUS / 700) : 1;

const median = (a) => { const s = [...a].sort((x, y) => x - y); return s[Math.floor(s.length / 2)] ?? 0; };

/** 告警区：取储罐最密处（抗离群的中位数 + 邻域质心）；无罐则用数据范围中心 */
function computeAlertCenter() {
  const tanks = PARK?.tanks ?? [];
  if (!tanks.length) return new THREE.Vector3(EXT.cx, 0, EXT.cz);
  const mx = median(tanks.map((t) => t.x));
  const mz = median(tanks.map((t) => t.z));
  const near = tanks.filter((t) => Math.hypot(t.x - mx, t.z - mz) < 700);
  const cx = near.reduce((s, t) => s + t.x, 0) / near.length;
  const cz = near.reduce((s, t) => s + t.z, 0) / near.length;
  return new THREE.Vector3(cx, 0, cz);
}

/** 地标：最高的烟囱；没有就用数据范围中心 */
function computeLandmarkPos() {
  const ch = [...(PARK?.chimneys ?? [])].sort((a, b) => b.h - a.h)[0];
  if (ch) return new THREE.Vector3(ch.x, 0, ch.z);
  return new THREE.Vector3(EXT.cx, 0, EXT.cz);
}

const CFG = {  // 程序化兜底城市参数（仅在数据缺失时使用）
  block: 34,
  cols: 26,
  rows: 20,
  alertCenter: new THREE.Vector3(-110, 0, -10),
  alertRadius: 138,
  landmarkPos: new THREE.Vector3(70, 0, 30),
  // 数据园区
  parkName: META.name || '化学工业园区',
  buildingCount: PARK_OK ? PARK.buildings.length : 0,
  fallback: !PARK_OK,
};

if (PARK_OK) {
  CFG.alertCenter.copy(computeAlertCenter());
  CFG.alertRadius = Math.max(120, Math.min(520, 0.085 * Math.max(EXT.w, EXT.d)));
  CFG.landmarkPos.copy(computeLandmarkPos());
}

const CITY_W = CFG.cols * CFG.block;   // 884（兜底城市）
const CITY_D = CFG.rows * CFG.block;   // 680

/* ---------------------------------------------------------------- 基础三件套 */
const app = container;

const renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: 'high-performance' });
const lowRenderProfile = _qs.get('detail') === 'low';
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 1.5));
renderer.setSize(Math.max(1, container.clientWidth), Math.max(1, container.clientHeight));
renderer.toneMapping = THREE.ACESFilmicToneMapping;
renderer.toneMappingExposure = 1.12;
renderer.shadowMap.enabled = true;
renderer.shadowMap.type = THREE.PCFShadowMap;
// Geometry and the sun are static: reuse the shadow map while orbiting.
renderer.shadowMap.autoUpdate = false;
renderer.shadowMap.needsUpdate = true;
renderer.outputColorSpace = THREE.SRGBColorSpace;
app.appendChild(renderer.domElement);

const scene = new THREE.Scene();
scene.background = new THREE.Color(0x030912);
// 场景尺度从「几百米」变成「几公里」：雾密度必须同比缩小，否则整片被雾吃掉
scene.fog = new THREE.FogExp2(0x030912, PARK_OK ? 0.000032 : 0.00042);

// 远/近裁剪面按尺度自适应（近裁剪面太小会让远处深度精度变差、薄面互闪）
const camera = new THREE.PerspectiveCamera(
  40, Math.max(1, container.clientWidth) / Math.max(1, container.clientHeight),
  PARK_OK ? 50 : 20,
  PARK_OK ? 40000 : 8000,
);

/* 相机自适应：fitRadius = 0.5 × max(宽,深) × 1.35，保证园区刚好铺满画面
   target 抬到建筑质心上方 200m —— 楼体改成 hVis 之后，画面重心整体上移 */
const SC = META.sceneCenter ?? { x: EXT.cx, z: EXT.cz };
const TARGET_Y = PARK_OK ? 200 : 25;
const TARGET = new THREE.Vector3(SC.x, TARGET_Y, SC.z);

const CAM_AZ = THREE.MathUtils.degToRad(PARK_OK ? 54 : 45);
const CAM_EL = THREE.MathUtils.degToRad(PARK_OK ? 38 : 27);
/* 保留全园区的距离尺度，仰角提高至 38°，露出屋顶与道路层级。
   旧版 27° 机位的 PEAK_PX 验收数值不适用于当前机位。 */
const CAM_DIST = FIT_RADIUS * (PARK_OK ? 2.05 : 1.25);
const CAM_HOME = new THREE.Vector3(
  TARGET.x + Math.sin(CAM_AZ) * Math.cos(CAM_EL) * CAM_DIST,
  TARGET.y + Math.sin(CAM_EL) * CAM_DIST,
  TARGET.z + Math.cos(CAM_AZ) * Math.cos(CAM_EL) * CAM_DIST,
);
const CAM_INTRO = new THREE.Vector3(TARGET.x, CAM_HOME.y * 2.1, TARGET.z).add(
  new THREE.Vector3(CAM_HOME.x - TARGET.x, 0, CAM_HOME.z - TARGET.z).multiplyScalar(1.9),
);
camera.position.copy(CAM_HOME);

// ?cam=top —— 正俯视机位，用于和 OSM 平面图做对齐核对
if (_qs.get('cam') === 'top') {
  CAM_HOME.set(EXT.cx, FIT_RADIUS * 2.9, EXT.cz + FIT_RADIUS * 0.12);
  CAM_INTRO.copy(CAM_HOME);
}

const controls = new OrbitControls(camera, renderer.domElement);
controls.target.copy(TARGET);
controls.enableDamping = true;
controls.dampingFactor = 0.055;
controls.rotateSpeed = 0.55;
controls.zoomSpeed = 0.8;
controls.panSpeed = 0.6;
controls.minDistance = FIT_RADIUS * (PARK_OK ? 0.10 : 0.25);
controls.maxDistance = FIT_RADIUS * (PARK_OK ? 3.4 : 2.0);
controls.minPolarAngle = 0.18;
controls.maxPolarAngle = Math.PI * 0.47;
controls.autoRotate = false;
controls.autoRotateSpeed = 0.32;
controls.enabled = true; // 开场动画期间锁定

/* ---------------------------------------------------------------- 灯光 */
scene.add(new THREE.HemisphereLight(0x99bbeb, 0x15213a, 1.65));

const keyLight = new THREE.DirectionalLight(0xc3d9ff, 3.6);
keyLight.position.set(SC.x - 2600, 4800, SC.z + 1800);
keyLight.target.position.set(SC.x, 0, SC.z);
scene.add(keyLight.target);
keyLight.castShadow = true;
keyLight.shadow.mapSize.set(2048, 2048);
Object.assign(keyLight.shadow.camera, { left: -4600, right: 4600, top: 4600, bottom: -4600, near: 100, far: 14000 });
keyLight.shadow.bias = -0.00015;
keyLight.shadow.normalBias = 3;
keyLight.shadow.radius = 2;
scene.add(keyLight);

const fillLight = new THREE.DirectionalLight(0x477bcb, 1.5);
fillLight.position.set(SC.x + 3200, 1800, SC.z - 2800);
fillLight.target.position.set(SC.x, 0, SC.z);
scene.add(fillLight.target);
scene.add(fillLight);

const alertLight = new THREE.PointLight(0xff3a20, 22000, 720, 2);
alertLight.position.set(CFG.alertCenter.x, 46, CFG.alertCenter.z);
scene.add(alertLight);

const landmarkLight = new THREE.PointLight(0x35c8ff, 1800, 460, 2);
landmarkLight.position.set(CFG.landmarkPos.x, 120, CFG.landmarkPos.z);
scene.add(landmarkLight);

/* ---------------------------------------------------------------- 建筑立面贴图 */
function makeFacadeTexture() {
  const w = 64, h = 128;
  const cv = document.createElement('canvas');
  cv.width = w; cv.height = h;
  const g = cv.getContext('2d');

  g.fillStyle = '#0a1c33';
  g.fillRect(0, 0, w, h);

  // 竖向幕墙条纹
  for (let x = 0; x < w; x += 4) {
    const a = 0.10 + Math.random() * 0.22;
    g.fillStyle = `rgba(95,175,255,${a})`;
    g.fillRect(x, 0, 1.3, h);
  }
  // 楼层线
  for (let y = 0; y < h; y += 6) {
    g.fillStyle = 'rgba(130,195,255,0.16)';
    g.fillRect(0, y, w, 1);
  }
  // 零散亮窗
  for (let i = 0; i < 190; i++) {
    const x = Math.floor(Math.random() * (w / 4)) * 4;
    const y = Math.floor(Math.random() * (h / 6)) * 6;
    const warm = Math.random() < 0.32;
    g.fillStyle = warm ? 'rgba(255,190,100,0.6)' : 'rgba(140,220,255,0.58)';
    g.fillRect(x + 1, y + 1, 1.6, 2.6);
  }

  const tex = new THREE.CanvasTexture(cv);
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping;
  tex.repeat.set(1, 2);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.anisotropy = 4;
  return tex;
}
const facadeTex = makeFacadeTexture();

/* ---------------------------------------------------------------- 城市生成 */
const cityGroup = new THREE.Group();
scene.add(cityGroup);

const buildings = [];          // { x, z, w, d, h, idx }
const _m4 = new THREE.Matrix4();
const _q = new THREE.Quaternion();
const _pos = new THREE.Vector3();
const _scl = new THREE.Vector3();
const _col = new THREE.Color();

/** 用几个「高斯团」拼出不规则城市轮廓 */
const LOBES = [
  { x: -70, z: -30, r: 300, w: 1.05 },
  { x: 185, z: -185, r: 195, w: 0.85 },
  { x: -270, z: 130, r: 165, w: 0.72 },
  { x: 120, z: 155, r: 205, w: 0.92 },
  { x: 345, z: 40, r: 145, w: 0.66 },
  { x: -20, z: 250, r: 150, w: 0.6 },
];
function densityAt(x, z) {
  let d = 0;
  for (const l of LOBES) {
    const dx = x - l.x, dz = z - l.z;
    d += l.w * Math.exp(-(dx * dx + dz * dz) / (2 * l.r * l.r * 0.55));
  }
  return d;
}

/* ================================================================
   数据园区：真实 OSM 轮廓 → Shape → ExtrudeGeometry → 手动合并
   说明：
   - 真实轮廓是多边形，InstancedMesh 用不了，只能逐栋挤出后合并
   - vendor 里没有 BufferGeometryUtils，所以自己写「按 group 切片 + 数组拼装」的 merge
   - Shape 点用 (x, -z)：ExtrudeGeometry 之后 rotateX(-π/2) 会把 (x,y,z)→(x,z,-y)，
     不用 (x,-z) 整个园区会南北镜像
   - 侧墙 uv 乘 0.12（≈每 8m 一个纹理周期），否则幕墙贴图密到变纯色/闪烁
   - 顶盖与侧墙分开合并成 2 个 Mesh（沿用纯色顶面，避免"贴纸感"）
   ================================================================ */

function buildCity() {
  if (PARK_OK) return buildParkCity();
  return buildFallbackCity();
}

const makeAcc = () => ({ pos: [], nor: [], uv: [], col: [] });

function signedArea2D(pts) {
  let a = 0;
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    a += pts[j].x * pts[i].y - pts[i].x * pts[j].y;
  }
  return a / 2;
}

function appendGroup(acc, geo, group, color, su, sv) {
  const p = geo.attributes.position;
  const n = geo.attributes.normal;
  const u = geo.attributes.uv;
  const start = group ? group.start : 0;
  const end = group ? group.start + group.count : p.count;
  for (let i = start; i < end; i++) {
    acc.pos.push(p.getX(i), p.getY(i), p.getZ(i));
    acc.nor.push(n.getX(i), n.getY(i), n.getZ(i));
    // 非等比 UV：水平按弧长/24、竖直按高度/28（ExtrudeGeometry 的 uv 本身就是米）
    acc.uv.push(u.getX(i) * su, u.getY(i) * sv);
    acc.col.push(color.r, color.g, color.b);
  }
}

function accToGeometry(acc) {
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.Float32BufferAttribute(acc.pos, 3));
  g.setAttribute('normal', new THREE.Float32BufferAttribute(acc.nor, 3));
  g.setAttribute('uv', new THREE.Float32BufferAttribute(acc.uv, 2));
  g.setAttribute('color', new THREE.Float32BufferAttribute(acc.col, 3));
  g.computeBoundingSphere();
  return g;
}

/* ================================================================
   建筑体块 —— 只出"体"，不出"片"
   - ?detail=low：纯体块（一栋一个挤出体）
   - med/high：裙房（真实轮廓，低） + 塔楼（轮廓内缩，到 hVis）
     → 有进退关系，但塔楼是轮廓子集，绝不穿墙
   - 立面丰富度交给贴图（materials.js 四族），几何里不放窗片/栏杆/楼梯
   - 主体 UV：水平 u = 弧长/64，竖直 v = y/96；小型附加体沿用自己的尺度
   ================================================================ */
/* 每族 3 个色调变体：逐栋确定性分配，让相邻建筑有细微色差（hightopo 那种成组但不同色） */
const VARIANTS = 3;
const ACC = { roof: makeAcc() };
for (let i = 0; i < VARIANTS; i++) { ACC['curtain' + i] = makeAcc(); ACC['clad' + i] = makeAcc(); }
const MAT = makeMaterials(THREE, renderer);
const SU = 1 / 64;   // 主体水平：64m 一个纹理周期
const SV = 1 / 96;   // 主体竖直：96m 一个纹理周期，适应示意夸张高度

/** 取某族某变体的累加器 / 材质 */
const accOf = (fam, v) => ACC[fam + (v ?? 0)] ?? ACC[fam + '0'] ?? ACC.roof;
const matOf = (fam, v) => (fam === 'roof' ? MAT.roof : (MAT[fam]?.[v ?? 0] ?? MAT[fam][0]));

/** 轮廓内缩：每条边沿内侧法线平移 d，再求相邻边交点 */
function insetPoly(pts, d) {
  const n = pts.length;
  if (n < 3) return null;
  const edges = [];
  for (let i = 0; i < n; i++) {
    const a = pts[i], b = pts[(i + 1) % n];
    let dx = b.x - a.x, dy = b.y - a.y;
    const L = Math.hypot(dx, dy) || 1;
    dx /= L; dy /= L;
    edges.push({ px: a.x - dy * d, py: a.y + dx * d, dx, dy }); // CCW → 左法线朝内
  }
  const out = [];
  for (let i = 0; i < n; i++) {
    const A = edges[(i + n - 1) % n], B = edges[i];
    const den = A.dx * B.dy - A.dy * B.dx;
    if (Math.abs(den) < 1e-6) { out.push(new THREE.Vector2(B.px, B.py)); continue; }
    const t = ((B.px - A.px) * B.dy - (B.py - A.py) * B.dx) / den;
    out.push(new THREE.Vector2(A.px + A.dx * t, A.py + A.dy * t));
  }
  const a0 = Math.abs(signedArea2D(pts));
  const a1 = signedArea2D(out);
  if (out.length < 3 || a1 <= 0 || a1 < a0 * 0.35) return null;
  return out;
}

function appendExtrude(shape, depth, y0, cSide, cCap, family, variant = 0) {
  let geo;
  try {
    geo = new THREE.ExtrudeGeometry(shape, { depth, bevelEnabled: false, curveSegments: 1 });
  } catch { return false; }
  geo.rotateX(-Math.PI / 2);
  if (y0) geo.translate(0, y0, 0);
  const sideAcc = accOf(family, variant);
  for (const grp of geo.groups) {
    if (grp.materialIndex === 1) appendGroup(sideAcc, geo, grp, cSide, SU, SV);
    else appendGroup(ACC.roof, geo, grp, cCap, SU, SU);
  }
  geo.dispose();
  return true;
}

/** 点在环内（射线法），供 ?check=1 复验屋顶设备是否越界 */
function pointInRing(px, pz, ring) {
  let inside = false;
  const n = ring.length / 2;
  for (let i = 0, j = n - 1; i < n; j = i++) {
    const xi = ring[i * 2], zi = ring[i * 2 + 1];
    const xj = ring[j * 2], zj = ring[j * 2 + 1];
    if ((zi > pz) !== (zj > pz) && px < ((xj - xi) * (pz - zi)) / (zj - zi) + xi) inside = !inside;
  }
  return inside;
}

/**
 * ?check=1 几何自检：五项必须全为 0
 *   nan       —— 合并几何里出现 NaN（旧的 bandH[undefined] 就是这个症状）
 *   shard     —— 无厚度贴片 / 退化三角形
 *   penet     —— 屋顶设备越出真实轮廓（穿墙）
 *   inward    —— 三角形绕序与法线反向（黑面来源）
 *   groundHit —— 落地 L2 压到真实道路
 */
function runChecks(ACC, stat) {
  const res = { nan: 0, shard: 0, penet: 0, inward: 0, groundHit: stat.roadHits | 0, tris: 0, byFam: {} };
  for (const fam of Object.keys(ACC)) {
    const a = ACC[fam];
    let fNan = 0, fInward = 0, fTris = 0;
    for (const arr of [a.pos, a.nor, a.uv, a.col]) {
      for (let i = 0; i < arr.length; i++) if (!Number.isFinite(arr[i])) fNan++;
    }
    const p = a.pos, n = a.nor;
    for (let i = 0; i + 8 < p.length; i += 9) {
      fTris++;
      const ax = p[i + 3] - p[i], ay = p[i + 4] - p[i + 1], az = p[i + 5] - p[i + 2];
      const bx = p[i + 6] - p[i], by = p[i + 7] - p[i + 1], bz = p[i + 8] - p[i + 2];
      const cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
      const area2 = Math.hypot(cx, cy, cz);
      if (!Number.isFinite(area2) || area2 < 1e-6) { res.shard++; continue; }
      if (cx * n[i] + cy * n[i + 1] + cz * n[i + 2] < 0) fInward++;
    }
    res.nan += fNan; res.inward += fInward; res.tris += fTris;
    res.byFam[fam] = `${fNan}n/${fInward}i/${fTris}t`;
  }
  res.shard += stat.quads | 0;
  for (const b of stat.roofList ?? []) {
    const cs = [
      [b.x - b.w / 2, b.z - b.d / 2], [b.x + b.w / 2, b.z - b.d / 2],
      [b.x + b.w / 2, b.z + b.d / 2], [b.x - b.w / 2, b.z + b.d / 2],
    ];
    for (const [px, pz] of cs) if (!pointInRing(px, pz, b.ring)) res.penet++;
  }
  res.ok = res.nan === 0 && res.shard === 0 && res.penet === 0 && res.inward === 0 && res.groundHit === 0;
  return res;
}

function buildParkCity() {
  const alertC = CFG.alertCenter;
  const ar = CFG.alertRadius;
  const red = new THREE.Color(1.6, 0.5, 0.4);
  const baseCol = new THREE.Color();
  const capCol = new THREE.Color();
  const lowDetail = String(_qs.get('detail') ?? 'med').toLowerCase() === 'low';
  const colRng = makeRng(20261101);   // 逐栋色相/明度/变体的确定性抖动
  let n = 0;

  for (const b of PARK.buildings) {
    const ring = b.rings?.[0];
    if (!ring || ring.length < 6) continue;

    const pts = [];
    for (let i = 0; i < ring.length; i += 2) pts.push(new THREE.Vector2(ring[i], -ring[i + 1]));
    if (signedArea2D(pts) < 0) pts.reverse();          // 外环 CCW
    const shape = new THREE.Shape(pts);
    for (let r = 1; r < b.rings.length; r++) {
      const hr = b.rings[r];
      if (!hr || hr.length < 6) continue;
      const hp = [];
      for (let i = 0; i < hr.length; i += 2) hp.push(new THREE.Vector2(hr[i], -hr[i + 1]));
      if (signedArea2D(hp) > 0) hp.reverse();          // 洞 CW
      shape.holes.push(new THREE.Path(hp));
    }

    const hVis = displayHeight(b);

    let cx = 0, cz = 0;
    for (let i = 0; i < ring.length; i += 2) { cx += ring[i]; cz += ring[i + 1]; }
    cx /= ring.length / 2; cz /= ring.length / 2;

    const inAlert = false; // Risk color is driven by backend alerts, never fixed geometry.
    const t = Math.min(1, hVis / 320);
    // 立面顶点色：低饱和冷灰蓝基底 + 逐栋色相/明度微差（hightopo 那种"成组但不同色"）
    const hue = 0.601 + colRng.range(-0.018, 0.018);
    const sat = 0.32 + colRng.range(-0.035, 0.035);
    const lig = 0.57 + t * 0.12 + colRng.range(-0.045, 0.045);
    baseCol.setHSL(hue, sat, lig);
    capCol.copy(baseCol).multiplyScalar(1.14);
    if (inAlert) { baseCol.setRGB(1.6, 0.5, 0.4); capCol.setRGB(1.35, 0.44, 0.36); }

    const area = Math.abs(signedArea2D(pts));
    const cls = area < 800 ? 'A' : area < 4000 ? 'B' : 'C';
    const family = area < 1600 && hVis > 150 ? 'curtain' : 'clad';
    const variant = colRng.int(0, VARIANTS - 1);
    b._cls = cls;
    b._roofRing = ring;

    if (lowDetail || cls === 'A') {
      appendExtrude(shape, hVis, 0, baseCol, capCol, family, variant);         // 纯体块
    } else {
      const podH = hVis * (cls === 'C' ? 0.16 : 0.13);
      appendExtrude(shape, podH, 0, baseCol, capCol, 'clad', variant);         // 裙房：真实轮廓
      const inner = insetPoly(pts, cls === 'C' ? 5.0 : 3.5);
      if (inner) {
        b._roofRing = inner.flatMap(v => [v.x, -v.y]);
        const s2 = new THREE.Shape(inner);
        for (const h of shape.holes) s2.holes.push(h.clone());
        appendExtrude(s2, hVis - podH, podH, baseCol, capCol, family, variant); // 塔楼：内缩轮廓
      } else {
        appendExtrude(shape, hVis - podH, podH, baseCol, capCol, family, variant);
      }
    }
    // A raised coping follows the actual roof polygon; all surfaces have thickness.
    if (!lowDetail && shape.holes.length === 0) {
      const topPts = b._roofRing === ring ? pts : b._roofRing.reduce((a, _, i, r) => {
        if (i % 2 === 0) a.push(new THREE.Vector2(r[i], -r[i + 1]));
        return a;
      }, []);
      const inside = insetPoly(topPts, 1.8);
      if (inside && inside.every(v => pointInRing(v.x, -v.y, b._roofRing))) {
        const rim = new THREE.Shape(topPts);
        rim.holes.push(new THREE.Path([...inside].reverse()));
        const edgeColor = baseCol.clone().multiplyScalar(1.22);
        appendExtrude(rim, 2.6, hVis, edgeColor, edgeColor, 'clad', variant);
      }
    }
    n++;

  }

  /* ================================================================
     L2 细节层（虚构）—— 固定 seed，且不得压真实道路；全部并入上面两个大几何
     ================================================================ */
  const tGen = performance.now();
  const detailKey = String(_qs.get('detail') ?? 'med').toLowerCase();
  const detailMul = detailKey === 'low' ? 0.35 : detailKey === 'high' ? 1.8 : 1;
  const rng = makeRng(20261101);
  const l2Group = new THREE.Group();
  l2Group.name = 'L2';
  scene.add(l2Group);

  const stat = { boxes: 0, quads: 0, meshes: 0, roadHits: 0 };
  const roadRef = { idx: null };   // 由 roads 模块填充，pushBox 用它做「不压道路」自检
  const _bq = new THREE.Quaternion();
  const _bp = new THREE.Vector3();
  const _bs = new THREE.Vector3();
  const _bm = new THREE.Matrix4();
  const _rot = new THREE.Matrix4();
  const YAXIS = new THREE.Vector3(0, 1, 0);

  /** 把（可变换的）几何区间追加进累加器：position 乘 mtx、normal 乘 rot（纯旋转） */
  const appendMeshRange = (acc, geo, grp, color, su, sv, mtx, rot) => {
    const p = geo.attributes.position, n = geo.attributes.normal, u = geo.attributes.uv;
    const start = grp.start, end = grp.start + grp.count;
    for (let i = start; i < end; i++) {
      _bp.set(p.getX(i), p.getY(i), p.getZ(i)).applyMatrix4(mtx);
      acc.pos.push(_bp.x, _bp.y, _bp.z);
      _bp.set(n.getX(i), n.getY(i), n.getZ(i)).applyMatrix4(rot);
      acc.nor.push(_bp.x, _bp.y, _bp.z);
      acc.uv.push(u.getX(i) * su, u.getY(i) * sv);
      acc.col.push(color.r, color.g, color.b);
    }
  };

  // 必须用非索引几何：按属性顺序追加时，索引几何会被拼成错误的三角形（"随机杂片"的来源）
  const UNIT_BOX = new THREE.BoxGeometry(1, 1, 1).toNonIndexed();

  /** 追加一个盒子（底面省略）：侧墙→指定材质族+变体，顶面→屋面族；UV 按米 */
  const pushBox = ({ x, y, z, w, h, d, rotY = 0, color, capColor, mat = 'clad', variant = 1 }) => {
    _bp.set(x, y + h / 2, z);
    _bq.setFromAxisAngle(YAXIS, rotY);
    _bs.set(w, h, d);
    _bm.compose(_bp, _bq, _bs);
    _rot.makeRotationY(rotY);
    const su = Math.max(w, d) / 24;   // 水平按米
    const sv = h / 28;                // 竖直按米
    const sideTarget = accOf(mat, variant);
    for (const grp of UNIT_BOX.groups) {
      if (grp.materialIndex === 3) continue;
      if (grp.materialIndex === 2) appendMeshRange(ACC.roof, UNIT_BOX, grp, capColor ?? color, su, su, _bm, _rot);
      else appendMeshRange(sideTarget, UNIT_BOX, grp, color, su, sv, _bm, _rot);
    }
    stat.boxes++;
    const mod = stat.module || 'other';
    stat.byModule = stat.byModule || {};
    stat.byModule[mod] = (stat.byModule[mod] || 0) + 1;
    // 自检：落地部件（y<3）是否落在真实道路走廊里
    if (y < 3 && roadRef.idx && !roadRef.idx.isFree(x, z, 0)) {
      stat.roadHits++;
      stat.hits = stat.hits || [];
      if (stat.hits.length < 4) stat.hits.push(`${Math.round(x)},${Math.round(z)} y${Math.round(y)} w${Math.round(w)} d${Math.round(d)}`);
    }
  };

  const l2Roads = [];   // 路面/路缘/车道线/高架 —— 键盘 2 与 HUD 开关要一起切
  const l2ctx = {
    THREE, PARK, META, CFG, EXT, rng, detail: detailMul, detailKey, stat,
    pushBox,
    add: (obj, name) => {
      obj.name = name || 'l2';
      obj.frustumCulled = false;
      l2Group.add(obj);
      stat.meshes++;
      if (/^roads|^viaduct/.test(name || '')) l2Roads.push(obj);
      return obj;
    },
  };

  // 顺序很重要：道路先建索引，后面的模块用它做「L2 不压真实道路」检测
  buildRoadsL2(l2ctx);
  roadRef.idx = l2ctx.roadIndex;
  stat.module = 'roof'; buildBuildingsL2(l2ctx);
  stat.module = 'rack'; buildEquipmentL2(l2ctx);
  stat.module = 'env'; buildEnvL2(l2ctx);
  stat.module = null;
  UNIT_BOX.dispose();
  CFG.genMs = performance.now() - tGen;
  CFG.detailList = { key: detailKey, mul: detailMul };
  CFG.l2Stats = stat;
  CFG.l2Roads = l2Roads;
  if (_qs.get('check') === '1') CFG.check = runChecks(ACC, stat);

  // 四族材质 × 3 色调变体：每个非空累加器出一个 mesh（draw call 约 7 个）
  const bodyMeshes = [];
  for (const key of Object.keys(ACC)) {
    const acc = ACC[key];
    if (!acc.pos.length) continue;
    const fam = key.startsWith('curtain') ? 'curtain' : key.startsWith('clad') ? 'clad' : 'roof';
    const variant = fam === 'roof' ? 0 : Number(key.slice(fam.length)) || 0;
    const mesh = new THREE.Mesh(accToGeometry(acc), matOf(fam, variant));
    mesh.frustumCulled = false;
    mesh.name = `park-body-${key}`;
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    cityGroup.add(mesh);
    bodyMeshes.push(mesh);
  }
  CFG.bodyMetrics = {
    buildings: n,
    tris: bodyMeshes.reduce((s, m) => s + m.geometry.attributes.position.count / 3, 0),
    verts: bodyMeshes.reduce((s, m) => s + m.geometry.attributes.position.count, 0),
  };

  buildParkGround();
  buildParkTanks();
  CFG.industrialDetails = buildIndustrialDetails(THREE, PARK, cityGroup, detailKey);
}

/** 园区地面：landuse 边界色块 + 发光边线 + 水域（全部合并，避免 draw call 爆炸） */
function buildParkGround() {
  const toPts = (flat) => {
    const pts = [];
    for (let i = 0; i < flat.length; i += 2) pts.push(new THREE.Vector2(flat[i], -flat[i + 1]));
    if (pts.length >= 3 && signedArea2D(pts) < 0) pts.reverse();
    return pts;
  };

  /** 把多个多边形合并成一个非索引 BufferGeometry（逐个 toNonIndexed 后拼 position） */
  const mergePolys = (polyList, y) => {
    const chunks = [];
    for (const flat of polyList) {
      const pts = toPts(flat);
      if (pts.length < 3) continue;
      const geo = new THREE.ShapeGeometry(new THREE.Shape(pts));
      geo.rotateX(-Math.PI / 2);
      const nonIdx = geo.index ? geo.toNonIndexed() : geo;
      const arr = nonIdx.attributes.position.array;
      for (let i = 0; i < arr.length; i++) chunks.push(arr[i]);
      if (nonIdx !== geo) nonIdx.dispose();
      geo.dispose();
    }
    if (!chunks.length) return null;
    const out = new THREE.BufferGeometry();
    out.setAttribute('position', new THREE.Float32BufferAttribute(chunks, 3));
    out.computeVertexNormals();
    out.translate(0, y, 0);
    out.computeBoundingSphere();
    return out;
  };

  const g = new THREE.Group();

  const fillGeo = mergePolys((PARK.boundary ?? []).map((b) => b.p), 0.3);
  if (fillGeo) {
    const ground = new THREE.Mesh(fillGeo, new THREE.MeshStandardMaterial({
      color: 0x040b14, roughness: 0.96, metalness: 0.08, side: THREE.DoubleSide,
    }));
    ground.receiveShadow = true;
    g.add(ground);
  }

  // 边界线：所有多边形边合并成一个 LineSegments
  const segs = [];
  for (const b of PARK.boundary ?? []) {
    const pts = toPts(b.p);
    if (pts.length < 3) continue;
    for (let i = 0; i < pts.length; i++) {
      const a = pts[i], c = pts[(i + 1) % pts.length];
      segs.push(a.x, 0.9, -a.y, c.x, 0.9, -c.y);
    }
  }
  if (segs.length) {
    const lg = new THREE.BufferGeometry();
    lg.setAttribute('position', new THREE.Float32BufferAttribute(segs, 3));
    g.add(new THREE.LineSegments(lg, new THREE.LineBasicMaterial({
      color: 0x356384, transparent: true, opacity: 0.2,
      blending: THREE.AdditiveBlending, depthWrite: false,
    })));
  }

  const waterGeo = mergePolys(PARK.waters ?? [], 0.15);
  if (waterGeo) {
    g.add(new THREE.Mesh(waterGeo, new THREE.MeshBasicMaterial({
      color: 0x0a2b4d, transparent: true, opacity: 0.85, depthWrite: false, side: THREE.DoubleSide,
    })));
  }

  g.traverse((o) => { o.frustumCulled = false; });
  cityGroup.add(g);
}

/** 储罐 / 烟囱：真实位置与示意尺度；主体和工业细节分组实例化。 */
function buildParkTanks() {
  const tanks = PARK.tanks ?? [];
  const chimneys = PARK.chimneys ?? [];
  const g = new THREE.Group();
  const _p = new THREE.Vector3();
  const _q = new THREE.Quaternion();
  const _s = new THREE.Vector3();
  const _m = new THREE.Matrix4();

  if (tanks.length) {
    // 罐体：单位圆柱（半径 1、高 1、底部对齐），实例缩放成 (r, h, r)
    const bodyGeo = new THREE.CylinderGeometry(1, 1, 1, 48, 1, false);
    bodyGeo.translate(0, 0.5, 0);
    const tankMat = MAT.tank.clone();
    tankMat.vertexColors = false;
    // 罐体 UV：一周 2 个纹理周期、竖直 3 个（≈84m，匹配 80–90m 罐高）
    if (tankMat.map) { tankMat.map = tankMat.map.clone(); tankMat.map.repeat.set(2, 3); tankMat.map.needsUpdate = true; }
    const body = new THREE.InstancedMesh(bodyGeo, tankMat, tanks.length);
    const capGeo = new THREE.ConeGeometry(1, 0.14, 48);

    const caps = new THREE.InstancedMesh(capGeo, new THREE.MeshStandardMaterial({
      color: 0x6e9fb8, roughness: 0.48, metalness: 0.4,
    }), tanks.length);

    tanks.forEach((t, i) => {
      // 储罐同样按「示意夸张」处理：半径 ×1.8，高度 80–90m（真实 h 多为 15m，1080p 下只有几像素）
      const rh = 80 + (i % 11);
      const rr = t.r * 1.8;
      _p.set(t.x, 0, t.z);
      _q.identity();
      _s.set(rr, rh, rr);
      _m.compose(_p, _q, _s);
      body.setMatrixAt(i, _m);
      _p.set(t.x, rh + rr * 0.07, t.z);
      _s.set(rr * 0.99, rr, rr * 0.99);
      _m.compose(_p, _q, _s);
      caps.setMatrixAt(i, _m);
    });
    body.instanceMatrix.needsUpdate = true;
    caps.instanceMatrix.needsUpdate = true;
    body.frustumCulled = false;
    caps.frustumCulled = false;
    body.castShadow = caps.castShadow = true;
    body.receiveShadow = caps.receiveShadow = true;
    g.add(body, caps);
  }

  if (chimneys.length) {
    const chGeo = new THREE.CylinderGeometry(0.62, 1, 1, 10, 1, false);
    chGeo.translate(0, 0.5, 0);
    const chims = new THREE.InstancedMesh(chGeo, new THREE.MeshStandardMaterial({
      color: 0x5a6070, emissive: new THREE.Color(0x201a18), emissiveIntensity: 0.5,
      roughness: 0.9, metalness: 0.2,
    }), chimneys.length);
    chimneys.forEach((c, i) => {
      _p.set(c.x, 0, c.z);
      _q.identity();
      // 烟囱沿用同一套夸张公式，保证「烟囱 > 储罐 > 厂房」的层级不被破坏
      const chVis = Math.min(520, Math.max(60, 26 * Math.pow(Math.max(1, c.h), 0.68)));
      _s.set(c.r * 1.6, chVis, c.r * 1.6);
      _m.compose(_p, _q, _s);
      chims.setMatrixAt(i, _m);
    });
    chims.instanceMatrix.needsUpdate = true;
    chims.frustumCulled = false;
    g.add(chims);
  }

  scene.add(g);
}

function buildFallbackCity() {
  const x0 = -CITY_W / 2 + CFG.block / 2;
  const z0 = -CITY_D / 2 + CFG.block / 2;
  const inner = CFG.block - 11;

  for (let i = 0; i < CFG.cols; i++) {
    for (let j = 0; j < CFG.rows; j++) {
      const cx = x0 + i * CFG.block;
      const cz = z0 + j * CFG.block;
      const dens = densityAt(cx, cz);
      if (Math.random() > dens * 1.65) continue;

      // 街区内的建筑数量：2 / 4 个，按子格排布
      const n = dens > 0.62 ? 4 : 2;
      const half = inner / 2;
      const slots = n === 1
        ? [[0, 0]]
        : n === 2
          ? [[-half * 0.5, 0], [half * 0.5, 0]]
          : [
              [-half * 0.5, -half * 0.5], [half * 0.5, -half * 0.5],
              [-half * 0.5, half * 0.5], [half * 0.5, half * 0.5],
            ];
      const cellSize = n === 1 ? inner : inner * 0.46;

      for (const [ox, oz] of slots) {
        const bx = cx + ox + (Math.random() - 0.5) * 2.5;
        const bz = cz + oz + (Math.random() - 0.5) * 2.5;

        const distToCenter = Math.hypot(bx, bz);
        const cbd = 1 + 1.7 * Math.exp(-(distToCenter * distToCenter) / (2 * 175 * 175));

        const w = cellSize * (0.68 + Math.random() * 0.32);
        const d = cellSize * (0.68 + Math.random() * 0.32);
        // 高度与占地成比例，避免出现"针状"超细高楼
        let h = Math.min(w, d) * (0.9 + Math.pow(Math.random(), 1.6) * 2.8) * cbd;
        if (Math.random() < 0.03) h *= 1.9;
        h = Math.min(h, 168);

        // 少量超高层
        if (Math.random() < 0.022) h *= 2.0 + Math.random() * 1.3;

        buildings.push({ x: bx, z: bz, w, d, h, idx: buildings.length });
      }
    }
  }

  // —— 主体：实例化体块 ——
  const boxGeo = new THREE.BoxGeometry(1, 1, 1);
  boxGeo.translate(0, 0.5, 0);

  const facadeMat = new THREE.MeshStandardMaterial({
    map: facadeTex,
    emissiveMap: facadeTex,
    emissive: new THREE.Color(0x2a6ab8),
    emissiveIntensity: 0.92,
    roughness: 0.93,
    metalness: 0.05,
    color: 0xffffff,
  });
  // 顶面/底面用纯色：避免顶面也贴上幕墙图案而显得像"贴纸"
  const topMat = new THREE.MeshStandardMaterial({
    color: 0x143e6b, emissive: new THREE.Color(0x0e3f74), emissiveIntensity: 0.55,
    roughness: 0.97, metalness: 0.03,
  });
  const bottomMat = new THREE.MeshStandardMaterial({ color: 0x03070e, roughness: 1, metalness: 0 });
  const bodyMats = [facadeMat, facadeMat, topMat, bottomMat, facadeMat, facadeMat];

  const body = new THREE.InstancedMesh(boxGeo, bodyMats, buildings.length);

  buildings.forEach((b, i) => {
    _pos.set(b.x, 0, b.z);
    _scl.set(b.w, b.h, b.d);
    _q.identity();
    _m4.compose(_pos, _q, _scl);
    body.setMatrixAt(i, _m4);

    // 实例色只是"着色倍率"：贴图本身很暗，倍率要接近白，楼体才不会发黑
    const t = Math.min(1, b.h / 130);
    _col.setHSL(0.585, 0.24, 0.46 + t * 0.14);
    body.setColorAt(i, _col);
  });

  body.instanceMatrix.needsUpdate = true;
  if (body.instanceColor) body.instanceColor.needsUpdate = true;
  body.frustumCulled = false;
  cityGroup.add(body);

  // 楼顶发光板：只给超高层单独建实例。
  // 旧做法把全部楼的顶板塞进同一个 InstancedMesh，矮楼靠 y 缩放 0 隐藏，
  // 缩放到 0 会退化成一个与楼顶面完全共面的平面 → 抢深度，正是顶部闪烁的根源。
  const capList = buildings.filter((b) => b.h > 88);
  let roofs = null;
  if (capList.length > 0) {
    const roofGeo = new THREE.BoxGeometry(1, 2.4, 1);
    const roofMat = new THREE.MeshBasicMaterial({
      color: 0x3fbfe8,
      transparent: true,
      opacity: 0.26,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
    });
    roofs = new THREE.InstancedMesh(roofGeo, roofMat, capList.length);
    capList.forEach((b, j) => {
      _pos.set(b.x, b.h + 1.4, b.z); // 抬高，底边离楼顶 0.2，不与顶面共面
      _scl.set(b.w * 0.9, 1, b.d * 0.9);
      _m4.compose(_pos, _q, _scl);
      roofs.setMatrixAt(j, _m4);
      roofs.setColorAt(j, _col.setRGB(1, 1, 1)); // 默认保留材质本色
      b.capIdx = j;
    });
    roofs.instanceMatrix.needsUpdate = true;
    if (roofs.instanceColor) roofs.instanceColor.needsUpdate = true;
    roofs.frustumCulled = false;
    cityGroup.add(roofs);
  }

  // 告警区建筑染红（贴近穹顶越红）
  const ar = CFG.alertRadius;
  const red = new THREE.Color(0xff5a3a);
  buildings.forEach((b, i) => {
    const d = Math.hypot(b.x - CFG.alertCenter.x, b.z - CFG.alertCenter.z);
    if (d < ar) {
      const f = 1 - d / ar;
      _col.setRGB(1.6, 0.5, 0.4);
      body.setColorAt(i, _col);
      if (roofs && b.capIdx !== undefined) {
        roofs.setColorAt(b.capIdx, red.clone().multiplyScalar(0.75 + f * 0.25));
      }
    }
  });
  if (body.instanceColor) body.instanceColor.needsUpdate = true;
  if (roofs && roofs.instanceColor) roofs.instanceColor.needsUpdate = true;

  cityGroup.userData.body = body;
}

/* ---------------------------------------------------------------- 路网 */
const roadGroup = new THREE.Group();
scene.add(roadGroup);

function buildRoads() {
  if (PARK_OK) return buildParkRoads();
  return buildFallbackRoads();
}

/** 真实路网：3 档等级各合并成 1 个 LineSegments；车流沿主干折线跑（不平滑） */
function buildParkRoads() {
  // 路面/路缘/车道线/高架已交给 js/l2/roads.js（宽幅 + 路口裁断）；
  // 这里只保留沿主干跑的车流粒子。
  const mainPaths = [];
  for (const road of PARK.roads?.main ?? []) {
    const p = road.p;
    if (p && p.length >= 4) mainPaths.push(p);
  }

  // —— 车流：把主干折线转成弧长参数，粒子匀速走 ——
  const roads = [];
  for (const p of mainPaths) {
    const cum = [0];
    let len = 0;
    for (let i = 2; i < p.length; i += 2) {
      len += Math.hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1]);
      cum.push(len);
    }
    if (len > 20) roads.push({ p, cum, len });
  }

  const N = 360;
  const positions = new Float32Array(N * 3);
  const parts = [];
  for (let i = 0; i < N && roads.length; i++) {
    const r = roads[(Math.random() * roads.length) | 0];
    parts.push({ r, s: Math.random() * r.len, v: 12 + Math.random() * 26 });
  }
  const flowGeo = new THREE.BufferGeometry();
  flowGeo.setAttribute('position', new THREE.BufferAttribute(positions, 3));
  const flowPoints = new THREE.Points(flowGeo, new THREE.PointsMaterial({
    color: 0xffcf7a, size: 5.5, sizeAttenuation: true,
    transparent: true, opacity: 0.95, blending: THREE.AdditiveBlending, depthWrite: false,
  }));
  flowPoints.frustumCulled = false;
  roadGroup.add(flowPoints);

  const sampleAt = (r, s) => {
    const cum = r.cum;
    let lo = 1, hi = cum.length - 1;
    while (lo < hi) { const mid = (lo + hi) >> 1; if (cum[mid] < s) lo = mid + 1; else hi = mid; }
    const i = lo;
    const segLen = cum[i] - cum[i - 1] || 1;
    const f = Math.min(1, Math.max(0, (s - cum[i - 1]) / segLen));
    const x0 = r.p[(i - 1) * 2], z0 = r.p[(i - 1) * 2 + 1];
    const x1 = r.p[i * 2], z1 = r.p[i * 2 + 1];
    return [x0 + (x1 - x0) * f, z0 + (z1 - z0) * f];
  };

  return (dt) => {
    if (!roads.length) return;
    const arr = flowGeo.attributes.position.array;
    for (let i = 0; i < parts.length; i++) {
      const p = parts[i];
      p.s += p.v * dt;
      if (p.s > p.r.len) p.s -= p.r.len;
      const [x, z] = sampleAt(p.r, p.s);
      arr[i * 3] = x;
      arr[i * 3 + 1] = 9;
      arr[i * 3 + 2] = z;
    }
    flowGeo.attributes.position.needsUpdate = true;
  };
}

function buildFallbackRoads() {
  // 次级路网：按城市密度裁切的暗青网格（让城域边界不规则）
  const minor = [];
  const x0 = -CITY_W / 2;
  const z0 = -CITY_D / 2;
  const STEP = CFG.block;

  for (let i = 0; i <= CFG.cols; i++) {
    const x = x0 + i * STEP;
    for (let j = 0; j < CFG.rows; j++) {
      const zA = z0 + j * STEP;
      if (densityAt(x, zA + STEP / 2) < 0.22) continue;
      minor.push(x, 1.2, zA + 1.5, x, 1.2, zA + STEP - 1.5);
    }
  }
  for (let j = 0; j <= CFG.rows; j++) {
    const z = z0 + j * STEP;
    for (let i = 0; i < CFG.cols; i++) {
      const xA = x0 + i * STEP;
      if (densityAt(xA + STEP / 2, z) < 0.22) continue;
      minor.push(xA + 1.5, 1.2, z, xA + STEP - 1.5, 1.2, z);
    }
  }
  const minorGeo = new THREE.BufferGeometry();
  minorGeo.setAttribute('position', new THREE.Float32BufferAttribute(minor, 3));
  const minorMat = new THREE.LineBasicMaterial({
    color: 0x1a5f8f, transparent: true, opacity: 0.22, blending: THREE.AdditiveBlending,
  });
  roadGroup.add(new THREE.LineSegments(minorGeo, minorMat));

  // 主干道：琥珀色发光线管 + 车流粒子
  // 主干道沿街区缝隙走线，并按城域密度裁切（避免城外出现浮空线段）
  const mkSegments = (fixed, vertical) => {
    const span = vertical ? CITY_D : CITY_W;
    const segs = [];
    let cur = [];
    for (let s = -span / 2; s <= span / 2; s += 34) {
      const wob = Math.sin(s * 0.009) * 2.6;
      const px = vertical ? fixed + wob : s;
      const pz = vertical ? s : fixed + wob;
      if (densityAt(px, pz) > 0.2) {
        cur.push(new THREE.Vector3(px, 4.2, pz));
      } else {
        if (cur.length > 2) segs.push(cur);
        cur = [];
      }
    }
    if (cur.length > 2) segs.push(cur);
    return segs;
  };

  const arteryDefs = [
    ...mkSegments(-374, true), ...mkSegments(-34, true), ...mkSegments(306, true),
    ...mkSegments(-272, false), ...mkSegments(68, false),
  ];

  const curves = [];
  arteryDefs.forEach((pts) => {
    const curve = new THREE.CatmullRomCurve3(pts);
    curves.push(curve);
    const tube = new THREE.TubeGeometry(curve, 120, 1.5, 5, false);
    const mat = new THREE.MeshBasicMaterial({
      color: 0xffa22b, transparent: true, opacity: 0.9,
      blending: THREE.AdditiveBlending, depthWrite: false,
    });
    roadGroup.add(new THREE.Mesh(tube, mat));
  });

  // 城市外环路：最抓眼的琥珀色轮廓线
  const ringPts = [];
  for (let a = 0; a <= Math.PI * 2 + 0.001; a += Math.PI / 18) {
    const rr = 1 + Math.sin(a * 3 + 0.7) * 0.055;
    ringPts.push(new THREE.Vector3(Math.cos(a) * 452 * rr, 3.2, Math.sin(a) * 350 * rr));
  }
  const ringCurve = new THREE.CatmullRomCurve3(ringPts, true);
  curves.push(ringCurve);
  roadGroup.add(new THREE.Mesh(
    new THREE.TubeGeometry(ringCurve, 300, 1.5, 6, true),
    new THREE.MeshBasicMaterial({
      color: 0xff9a26, transparent: true, opacity: 0.8,
      blending: THREE.AdditiveBlending, depthWrite: false,
    }),
  ));

  // 车流：沿主干道运动的点
  const PER = 90;
  const total = curves.length * PER;
  const positions = new Float32Array(total * 3);
  const flow = [];
  let n = 0;
  curves.forEach((curve, ci) => {
    const len = curve.getLength();
    for (let k = 0; k < PER; k++) {
      flow.push({ curve, t: Math.random(), speed: (14 + Math.random() * 22) / len, ci });
      positions[n * 3] = 0; n++;
    }
  });
  const flowGeo = new THREE.BufferGeometry();
  flowGeo.setAttribute('position', new THREE.BufferAttribute(positions, 3));
  const flowMat = new THREE.PointsMaterial({
    color: 0xffcf7a, size: 3.4, sizeAttenuation: true,
    transparent: true, opacity: 0.95, blending: THREE.AdditiveBlending, depthWrite: false,
  });
  const flowPoints = new THREE.Points(flowGeo, flowMat);
  flowPoints.frustumCulled = false;
  roadGroup.add(flowPoints);

  const tmp = new THREE.Vector3();
  return (dt) => {
    const arr = flowGeo.attributes.position.array;
    for (let i = 0; i < flow.length; i++) {
      const f = flow[i];
      f.t += f.speed * dt;
      if (f.t > 1) f.t -= 1;
      f.curve.getPointAt(f.t, tmp);
      arr[i * 3] = tmp.x;
      arr[i * 3 + 1] = tmp.y + 1.2;
      arr[i * 3 + 2] = tmp.z;
    }
    flowGeo.attributes.position.needsUpdate = true;
  };
}

/* ---------------------------------------------------------------- 地面点阵 + 星空 */
function buildAtmosphere() {
  // 地面点阵
  const dots = [];
  const atmosphereRng = makeRng(42107);
  const R = Math.max(1500, FIT_RADIUS * 2.4), step = Math.max(26, R / 92);
  for (let x = -R; x <= R; x += step) {
    for (let z = -R; z <= R; z += step) {
      const d = Math.hypot(x, z);
      if (d > R) continue;
      const a = 1 - Math.min(1, d / R);
      if (atmosphereRng.next() > a * 0.5 + 0.08) continue;
      dots.push(x, -0.4, z);
    }
  }
  const dotGeo = new THREE.BufferGeometry();
  dotGeo.setAttribute('position', new THREE.Float32BufferAttribute(dots, 3));
  const dotMat = new THREE.PointsMaterial({
    color: 0x2e7fb8, size: 1.5, sizeAttenuation: true,
    transparent: true, opacity: 0.18, blending: THREE.AdditiveBlending, depthWrite: false,
  });
  scene.add(new THREE.Points(dotGeo, dotMat));

  // 城域基座柔光（让城市像"浮岛"而不是硬边矩形）
  const cv = document.createElement('canvas');
  cv.width = cv.height = 512;
  const g2 = cv.getContext('2d');
  const grd = g2.createRadialGradient(256, 256, 0, 256, 256, 256);
  grd.addColorStop(0, 'rgba(26,110,190,0.55)');
  grd.addColorStop(0.42, 'rgba(16,70,130,0.22)');
  grd.addColorStop(1, 'rgba(0,0,0,0)');
  g2.fillStyle = grd;
  g2.fillRect(0, 0, 512, 512);
  const hazeTex = new THREE.CanvasTexture(cv);
  hazeTex.colorSpace = THREE.SRGBColorSpace;
  const haze = new THREE.Mesh(
    new THREE.PlaneGeometry(R * 1.6, R * 1.6),
    new THREE.MeshBasicMaterial({
      map: hazeTex, transparent: true, opacity: 0.18,
      blending: THREE.AdditiveBlending, depthWrite: false,
    }),
  );
  haze.rotation.x = -Math.PI / 2;
  haze.position.y = -3;
  scene.add(haze);

  // 星空（半径必须随场景尺度放大：否则球壳会整个泡在园区里，变成一团白点雾）
  const stars = [];
  const starR = Math.max(1400, FIT_RADIUS * 4.2);
  for (let i = 0; i < 1500; i++) {
    const r = starR + atmosphereRng.next() * starR * 0.5;
    const th = atmosphereRng.next() * Math.PI * 2;
    const ph = Math.acos(atmosphereRng.next() * 0.92 + 0.04);
    stars.push(r * Math.sin(ph) * Math.cos(th), r * Math.cos(ph) * 0.85 + starR * 0.08, r * Math.sin(ph) * Math.sin(th));
  }
  const starGeo = new THREE.BufferGeometry();
  starGeo.setAttribute('position', new THREE.Float32BufferAttribute(stars, 3));
  const starMat = new THREE.PointsMaterial({
    color: 0x9fd0ff, size: 2.0, sizeAttenuation: false,
    transparent: true, opacity: 0.25, blending: THREE.AdditiveBlending, depthWrite: false,
  });
  const starField = new THREE.Points(starGeo, starMat);
  scene.add(starField);
  return starField;
}

/* ---------------------------------------------------------------- 告警穹顶 */
const domeUniforms = {
  uTime: { value: 0 },
  uColor: { value: new THREE.Color(0xff3a24) },
};

function buildAlertZone() {
  const group = new THREE.Group();
  group.position.copy(CFG.alertCenter);
  scene.add(group);

  const R = CFG.alertRadius;

  // 半透明能量罩
  const domeMat = new THREE.ShaderMaterial({
    uniforms: domeUniforms,
    transparent: true,
    blending: THREE.AdditiveBlending,
    depthWrite: false,
    side: THREE.FrontSide,
    vertexShader: /* glsl */`
      varying vec3 vNormalW;
      varying vec3 vPosW;
      varying vec2 vUv;
      void main() {
        vUv = uv;
        vNormalW = normalize(mat3(modelMatrix) * normal);
        vec4 wp = modelMatrix * vec4(position, 1.0);
        vPosW = wp.xyz;
        gl_Position = projectionMatrix * viewMatrix * wp;
      }
    `,
    fragmentShader: /* glsl */`
      uniform float uTime;
      uniform vec3 uColor;
      varying vec3 vNormalW;
      varying vec3 vPosW;
      varying vec2 vUv;
      void main() {
        vec3 V = normalize(cameraPosition - vPosW);
        float fres = pow(1.0 - abs(dot(normalize(vNormalW), V)), 2.1);
        float rim = pow(fres, 2.6);
        float band = sin(vPosW.y * 0.085 - uTime * 2.6) * 0.5 + 0.5;
        band = pow(band, 3.0);
        float grid = smoothstep(0.92, 1.0, fract(vUv.y * 26.0 + uTime * 0.05));
        float glow = fres * 0.9 + band * 0.45 * (0.3 + fres) + grid * fres * 0.5;
        vec3 col = uColor * glow;
        float a = clamp(rim * 0.48 + band * 0.035, 0.0, 0.9);
        gl_FragColor = vec4(col, a);
      }
    `,
  });
  const dome = new THREE.Mesh(new THREE.SphereGeometry(R, 56, 28, 0, Math.PI * 2, 0, Math.PI * 0.5), domeMat);
  group.add(dome);

  // 地面告警环
  const ringMat = new THREE.MeshBasicMaterial({
    color: 0xff4626, transparent: true, opacity: 0.85,
    blending: THREE.AdditiveBlending, depthWrite: false, side: THREE.DoubleSide,
  });
  const ring = new THREE.Mesh(new THREE.RingGeometry(R * 0.985, R * 1.0, 96), ringMat);
  ring.rotation.x = -Math.PI / 2;
  ring.position.y = 1.2;
  group.add(ring);

  const ring2 = new THREE.Mesh(new THREE.RingGeometry(R * 0.59, R * 0.6, 96), ringMat.clone());
  ring2.material.opacity = 0.45;
  ring2.rotation.x = -Math.PI / 2;
  ring2.position.y = 1.4;
  group.add(ring2);

  // 上升火星粒子
  const N = 260;
  const pos = new Float32Array(N * 3);
  const seed = [];
  for (let i = 0; i < N; i++) {
    const rad = Math.sqrt(Math.random()) * R * 0.92;
    const ang = Math.random() * Math.PI * 2;
    seed.push({
      rad, ang,
      y: Math.random() * R,
      speed: 8 + Math.random() * 26,
      h: R * (0.35 + Math.random() * 0.7),
    });
    pos[i * 3] = Math.cos(ang) * rad;
    pos[i * 3 + 1] = seed[i].y;
    pos[i * 3 + 2] = Math.sin(ang) * rad;
  }
  const emberGeo = new THREE.BufferGeometry();
  emberGeo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  const emberMat = new THREE.PointsMaterial({
    color: 0xff6a3a, size: 3.2, sizeAttenuation: true,
    transparent: true, opacity: 0.85, blending: THREE.AdditiveBlending, depthWrite: false,
  });
  const embers = new THREE.Points(emberGeo, emberMat);
  group.add(embers);

  return {
    group,
    update: (dt, t) => {
      domeUniforms.uTime.value = t;
      const pulse = 0.85 + Math.sin(t * 2.2) * 0.15;
      ring.scale.setScalar(pulse);
      ring.material.opacity = 0.32 + Math.sin(t * 2.2) * 0.14;
      ring2.scale.setScalar(1 + Math.sin(t * 1.4 + 1) * 0.08);
      alertLight.intensity = 22000 + Math.sin(t * 2.2) * 6000;

      const arr = emberGeo.attributes.position.array;
      for (let i = 0; i < N; i++) {
        const s = seed[i];
        s.y += s.speed * dt;
        if (s.y > s.h) s.y = 0;
        const ang = s.ang + t * 0.14;
        arr[i * 3] = Math.cos(ang) * s.rad;
        arr[i * 3 + 1] = s.y;
        arr[i * 3 + 2] = Math.sin(ang) * s.rad;
      }
      emberGeo.attributes.position.needsUpdate = true;
    },
  };
}

/* ---------------------------------------------------------------- 地标塔 */
let LANDMARK_H = 0;
function buildLandmark() {
  const g = new THREE.Group();
  g.position.copy(CFG.landmarkPos);
  scene.add(g);

  const H = PARK_OK ? Math.max(600, Math.min(620, FIT_RADIUS * 0.08)) : 245;
  LANDMARK_H = H;
  const K = H / 245; // 塔身横向尺寸随高度等比放大

  // 六棱晶体外框（上细下粗，像尖塔）
  const crystalGeo = new THREE.CylinderGeometry(9 * K, 26 * K, H, 6, 1, true);
  crystalGeo.translate(0, H / 2, 0);
  const edges = new THREE.LineSegments(
    new THREE.EdgesGeometry(crystalGeo),
    new THREE.LineBasicMaterial({ color: 0x4fd8ff, transparent: true, opacity: 0.55, blending: THREE.AdditiveBlending, depthWrite: false }),
  );
  g.add(edges);

  // 半透明晶体壳
  g.add(new THREE.Mesh(crystalGeo, new THREE.MeshBasicMaterial({
    color: 0x2bd2ff, transparent: true, opacity: 0.04,
    blending: THREE.AdditiveBlending, depthWrite: false, side: THREE.DoubleSide,
  })));

  // 内部光芯
  const coreGeo = new THREE.CylinderGeometry(5 * K, 15 * K, H * 0.94, 6, 1, true);
  coreGeo.translate(0, H * 0.47, 0);
  const coreMat = new THREE.MeshBasicMaterial({
    color: 0x46d8ff, transparent: true, opacity: 0.1,
    blending: THREE.AdditiveBlending, depthWrite: false, side: THREE.DoubleSide,
  });
  g.add(new THREE.Mesh(coreGeo, coreMat));

  // 塔尖
  const spire = new THREE.Mesh(
    new THREE.ConeGeometry(9 * K, 46 * K, 6),
    new THREE.MeshBasicMaterial({ color: 0x8af0ff, transparent: true, opacity: 0.35, blending: THREE.AdditiveBlending, depthWrite: false }),
  );
  spire.position.y = H + 18 * K;
  g.add(spire);

  // 横向光箍（随塔身收分）
  const hoops = [];
  const hoopMat = new THREE.MeshBasicMaterial({
    color: 0x9ff4ff, transparent: true, opacity: 0.45,
    blending: THREE.AdditiveBlending, depthWrite: false,
  });
  for (let i = 1; i <= 6; i++) {
    const yy = (H / 7) * i;
    const rr = 26 * K - (17 * K * yy) / H;
    const hoop = new THREE.Mesh(new THREE.TorusGeometry(rr + 1.4 * K, 0.4 * K, 6, 42), hoopMat);
    hoop.rotation.x = Math.PI / 2;
    hoop.position.y = yy;
    g.add(hoop);
    hoops.push(hoop);
  }

  // 垂直光柱
  const beamMat = new THREE.ShaderMaterial({
    uniforms: { uColor: { value: new THREE.Color(0x62dcff) }, uTime: { value: 0 } },
    transparent: true,
    blending: THREE.AdditiveBlending,
    depthWrite: false,
    side: THREE.DoubleSide,
    vertexShader: /* glsl */`
      varying vec2 vUv;
      void main() { vUv = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }
    `,
    fragmentShader: /* glsl */`
      uniform vec3 uColor; uniform float uTime;
      varying vec2 vUv;
      void main() {
        float fade = pow(1.0 - vUv.y, 2.2);
        float ripple = 0.75 + 0.25 * sin(vUv.y * 30.0 - uTime * 3.0);
        gl_FragColor = vec4(uColor * ripple, fade * 0.10);
      }
    `,
  });
  const beam = new THREE.Mesh(new THREE.CylinderGeometry(3 * K, 6 * K, H * 1.06, 20, 1, true), beamMat);
  beam.position.y = H * 0.53;
  g.add(beam);

  // 上升粒子
  const N = 90;
  const pos = new Float32Array(N * 3);
  const seeds = [];
  for (let i = 0; i < N; i++) {
    seeds.push({ ang: Math.random() * Math.PI * 2, rad: (8 + Math.random() * 16) * K, y: Math.random() * H, sp: (20 + Math.random() * 45) * K });
    pos[i * 3] = 0; pos[i * 3 + 1] = seeds[i].y; pos[i * 3 + 2] = 0;
  }
  const pGeo = new THREE.BufferGeometry();
  pGeo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  const pMat = new THREE.PointsMaterial({
    color: 0x9deeff, size: 2.0, sizeAttenuation: true,
    transparent: true, opacity: 0.55, blending: THREE.AdditiveBlending, depthWrite: false,
  });
  g.add(new THREE.Points(pGeo, pMat));

  return (dt, t) => {
    beamMat.uniforms.uTime.value = t;
    hoops.forEach((h, i) => {
      h.rotation.z = t * (0.5 + i * 0.1);
      h.material.opacity = 0.35 + Math.sin(t * 2 + i) * 0.22;
    });
    const arr = pGeo.attributes.position.array;
    for (let i = 0; i < N; i++) {
      const s = seeds[i];
      s.y += s.sp * dt;
      if (s.y > H) s.y = 0;
      const ang = s.ang + t * 0.6;
      arr[i * 3] = Math.cos(ang) * s.rad;
      arr[i * 3 + 1] = s.y;
      arr[i * 3 + 2] = Math.sin(ang) * s.rad;
    }
    pGeo.attributes.position.needsUpdate = true;
    landmarkLight.intensity = 1500 + Math.sin(t * 1.8) * 500;
  };
}

/* ---------------------------------------------------------------- 监测信标 */
/* ---------------------------------------------------------------- 监测信标（数据驱动） */
/* 5 个信标全部落在真实 POI 上：罐区 / 烟囱 / 最大装置 / 第二罐群 / 水务节点 */

// Vue owns the business state; this module owns only geometry, camera and animation.
const BEACONS = options.anchors.map(anchor=>({id:anchor.stationId,pos:anchor.position,color:'#57C8DC',name:anchor.name}));
const beaconGroup=new THREE.Group();scene.add(beaconGroup);
const hitTargets=[],beaconAnims=[];
function buildBeacons(){
 for(const b of BEACONS){
  const g=new THREE.Group();g.position.set(...b.pos);beaconGroup.add(g);
  const material=new THREE.MeshBasicMaterial({color:b.color,transparent:true,opacity:.85});
  const cone=new THREE.Mesh(new THREE.ConeGeometry(6.5*BEACON_SCALE,15*BEACON_SCALE,4),material);cone.rotation.x=Math.PI;cone.position.y=68*BEACON_SCALE;g.add(cone);
  const ring=new THREE.Mesh(new THREE.RingGeometry(10*BEACON_SCALE,12*BEACON_SCALE,40),new THREE.MeshBasicMaterial({color:b.color,transparent:true,opacity:.55,side:THREE.DoubleSide,depthWrite:false}));ring.rotation.x=-Math.PI/2;ring.position.y=4;g.add(ring);
  const beam=new THREE.Mesh(new THREE.CylinderGeometry(BEACON_SCALE,2*BEACON_SCALE,60*BEACON_SCALE,10),new THREE.MeshBasicMaterial({color:b.color,transparent:true,opacity:.22,depthWrite:false}));beam.position.y=30*BEACON_SCALE;g.add(beam);
  const hit=new THREE.Mesh(new THREE.SphereGeometry(27*BEACON_SCALE,8,8),new THREE.MeshBasicMaterial({visible:false}));hit.position.y=70*BEACON_SCALE;hit.userData.stationId=b.id;g.add(hit);hitTargets.push(hit);
  beaconAnims.push({id:b.id,group:g,cone,ring,beam,baseY:cone.position.y,offset:beaconAnims.length});
 }
}
buildCity();const updateRoads=buildRoads();const starField=buildAtmosphere();const alertZone=buildAlertZone();const updateLandmark=buildLandmark();buildBeacons();
alertZone.group.visible=false;alertLight.intensity=0;
const composer=new EffectComposer(renderer);composer.addPass(new RenderPass(scene,camera));
const bloom=new UnrealBloomPass(new THREE.Vector2(container.clientWidth,container.clientHeight),.20,.3,.97);composer.addPass(bloom);composer.addPass(new OutputPass());
let reduced=options.reducedMotion,disposed=false,raf=0,last=performance.now(),frame=0,flight=null,selected=null,riskEnabled=true,riskIds=new Set(),visible=true,allowedIds=new Set(options.stationIds);
const listeners=[];const listen=(target,name,handler)=>{target.addEventListener(name,handler);listeners.push(()=>target.removeEventListener(name,handler));};
const centerOf=ring=>{let x=0,z=0;for(let i=0;i<ring.length;i+=2){x+=ring[i];z+=ring[i+1]}return{x:x/(ring.length/2),z:z/(ring.length/2)}};
const centers=PARK.buildings.map(b=>centerOf(b.rings[0]));
const processCenter=centers.reduce((best,p)=>{const count=centers.filter(q=>Math.hypot(q.x-p.x,q.z-p.z)<650).length;return count>best.count?{...p,count}:best},{x:SC.x,z:SC.z,count:0});
function focus(target,distance){controls.autoRotate=false;options.onOrbit(false);const to=target.clone().add(new THREE.Vector3(.76,.64,.66).normalize().multiplyScalar(distance));flight={from:camera.position.clone(),to,fromTarget:controls.target.clone(),target,t:0};if(reduced){camera.position.copy(to);controls.target.copy(target);flight=null}}
function setView(name){const target=name==='tanks'?CFG.alertCenter.clone().setY(65):name==='core'?new THREE.Vector3(processCenter.x,130,processCenter.z):TARGET.clone();if(name==='overview'){flight={from:camera.position.clone(),to:CAM_HOME.clone(),fromTarget:controls.target.clone(),target,t:0};controls.autoRotate=false;options.onOrbit(false);if(reduced){camera.position.copy(CAM_HOME);controls.target.copy(target);flight=null}}else focus(target,name==='tanks'?1700:2400)}
const stopOrbit=()=>{flight=null;if(controls.autoRotate){controls.autoRotate=false;options.onOrbit(false)}};controls.addEventListener('start',stopOrbit);
const pointer=new THREE.Vector2(),raycaster=new THREE.Raycaster();let down=null;
listen(renderer.domElement,'pointerdown',e=>{down=[e.clientX,e.clientY]});
listen(renderer.domElement,'click',e=>{if(down&&Math.hypot(e.clientX-down[0],e.clientY-down[1])>6)return;const r=renderer.domElement.getBoundingClientRect();pointer.set((e.clientX-r.left)/r.width*2-1,-(e.clientY-r.top)/r.height*2+1);raycaster.setFromCamera(pointer,camera);const hit=raycaster.intersectObjects(hitTargets,false)[0];if(hit)options.onSelect(hit.object.userData.stationId)});
listen(renderer.domElement,'webglcontextlost',e=>{e.preventDefault();options.onError('3D图形上下文暂不可用，可切换页面后重试；业务数据仍可查看。')});
function resize(){if(disposed)return;const w=Math.max(1,container.clientWidth),h=Math.max(1,container.clientHeight);camera.aspect=w/h;camera.updateProjectionMatrix();renderer.setSize(w,h);composer.setSize(w,h)}
const observer=new ResizeObserver(resize);observer.observe(container);resize();
listen(document,'visibilitychange',()=>{visible=!document.hidden;last=performance.now()});
function updateRisk(){const anchor=BEACONS.find(b=>b.id===selected);const risky=!!anchor&&riskIds.has(selected);alertZone.group.visible=riskEnabled&&risky;if(anchor){alertZone.group.position.set(...anchor.pos);alertLight.position.set(anchor.pos[0],46,anchor.pos[2]);}alertLight.intensity=riskEnabled&&risky?16000:0;for(const b of beaconAnims){const color=riskIds.has(b.id)?0xef6464:b.id===selected?0xe8b45a:0x57c8dc;b.cone.material.color.setHex(color);b.ring.material.color.setHex(color);b.beam.material.color.setHex(color)}}
function animate(now){if(disposed)return;raf=requestAnimationFrame(animate);if(!visible||now-last<32)return;const dt=Math.min(.06,(now-last)/1000);last=now;const t=reduced?0:now/1000;
 if(flight){const f=flight;f.t=Math.min(1,f.t+dt/1.1);const e=f.t*f.t*(3-2*f.t);camera.position.lerpVectors(f.from,f.to,e);controls.target.lerpVectors(f.fromTarget,f.target,e);if(f.t===1)flight=null}controls.update(dt);
 if(!reduced){updateRoads(dt);updateLandmark(dt,t);if(alertZone.group.visible)alertZone.update(dt,t)}
 for(const b of beaconAnims){b.cone.rotation.y=t*(2*Math.PI/35)+b.offset;b.cone.position.y=b.baseY+Math.sin(t*2+b.offset)*3*BEACON_SCALE;b.ring.scale.setScalar(b.id===selected?1.3:1)}
 if(!alertZone.group.visible)alertLight.intensity=0;
 if(++frame%4===0){const labels=beaconAnims.map(b=>{b.group.visible=allowedIds.has(b.id);const p=new THREE.Vector3(0,b.cone.position.y+16*BEACON_SCALE,0).applyMatrix4(b.group.matrixWorld).project(camera);return{id:b.id,x:(p.x+1)*container.clientWidth/2,y:(1-p.y)*container.clientHeight/2,visible:allowedIds.has(b.id)&&p.z<1&&p.z>-1&&Math.abs(p.x)<.98&&Math.abs(p.y)<.94}});options.onLabels(labels)}
 composer.render();
}
raf=requestAnimationFrame(animate);options.onReady();
return {
 select(id,move=true){selected=id;updateRisk();const b=BEACONS.find(b=>b.id===id);if(b&&move)focus(new THREE.Vector3(b.pos[0],100,b.pos[2]),2700)},
 setRisk(ids,enabled=true){riskIds=new Set(ids);riskEnabled=enabled;updateRisk()},
 setRoads(on){roadGroup.visible=on;for(const object of (CFG.l2Roads??[]))object.visible=on},
 setStations(ids){allowedIds=new Set(ids)},
 setOrbit(on){flight=null;controls.autoRotate=on&&!reduced;options.onOrbit(controls.autoRotate)},
 setReducedMotion(value){reduced=value;if(value){controls.autoRotate=false;options.onOrbit(false)}},
 setView,
 diagnostics(){return{threeRevision:THREE.REVISION,active:!disposed,selected,autoRotate:controls.autoRotate,drawCalls:renderer.info.render.calls,geometries:renderer.info.memory.geometries,textures:renderer.info.memory.textures}},
 dispose(){if(disposed)return;disposed=true;cancelAnimationFrame(raf);observer.disconnect();listeners.forEach(fn=>fn());controls.removeEventListener('start',stopOrbit);controls.dispose();
 const geometries=new Set(),materials=new Set(),textures=new Set();scene.traverse(o=>{if(o.geometry)geometries.add(o.geometry);if(o.material)(Array.isArray(o.material)?o.material:[o.material]).forEach(m=>materials.add(m))});for(const m of materials){for(const value of Object.values(m))if(value?.isTexture)textures.add(value);if(m.uniforms)for(const uniform of Object.values(m.uniforms))if(uniform.value?.isTexture)textures.add(uniform.value);m.dispose()}geometries.forEach(g=>g.dispose());textures.forEach(t=>t.dispose());composer.passes.forEach(p=>p.dispose?.());composer.dispose();renderer.dispose();renderer.forceContextLoss();renderer.domElement.remove();scene.clear();}
};
}
