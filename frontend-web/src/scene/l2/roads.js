/**
 * js/l2/roads.js —— P1 道路系统（L1 推断宽度 + L2 虚构细节）
 *
 * L0（冻结）：PARK.roads 里的真实中心线折线，一个点都不改
 * L1（推断）：按等级夸张宽度 主干 50-60m / 次干 30-36 / 支路 14-18（逐条 ±抖动）
 * L2（虚构）：双侧发光路缘、车道虚线、路口补丁、1 座高架（含桥墩/护栏）
 *
 * 输出：
 *   1 个合并的路面 Mesh（含路口补丁）
 *   1 个路缘 LineSegments（双侧，加法混合）
 *   1 个车道线 LineSegments（虚线）
 *   高架：桥面 1 + 桥墩 Instanced 1 + 护栏 1
 *   同时把「道路走廊索引」写进 ctx.roadIndex，供建筑/装置模块做「L2 不压真实道路」检测
 */

const TIERS = [
  { key: 'main', width: [50, 60], surf: 0x152234, curb: 0xffb44d, lane: 0xffd9a8, dash: true, lanes: 3 },
  { key: 'secondary', width: [30, 36], surf: 0x101d2d, curb: 0xd9973f, lane: 0xffc98a, dash: true, lanes: 2 },
  { key: 'service', width: [14, 18], surf: 0x0c1929, curb: 0x2b7fb5, lane: 0x9fd0ff, dash: false, lanes: 0 },
];

const CELL = 60;

export function build(ctx) {
  const { THREE, PARK, rng } = ctx;
  const rand = rng;

  /* ---------------- 1. 读入 way + 推断宽度 ---------------- */
  const ways = [];
  for (const t of TIERS) {
    for (const road of PARK.roads?.[t.key] ?? []) {
      const p = road.p;
      if (!p || p.length < 4) continue;
      const pts = [];
      for (let i = 0; i < p.length; i += 2) pts.push([p[i], p[i + 1]]);
      const w = rand.range(t.width[0], t.width[1]);
      ways.push({ tier: t, pts, w, half: w / 2 });
    }
  }
  if (!ways.length) return { update: () => {} };

  /* ---------------- 2. 顶点聚类 → 路口 ---------------- */
  const VK = (x, z) => `${Math.round(x * 2)}|${Math.round(z * 2)}`; // 0.5m 量化
  const vmap = new Map();
  ways.forEach((way, wi) => {
    for (const [x, z] of way.pts) {
      const k = VK(x, z);
      let e = vmap.get(k);
      if (!e) { e = { x, z, ways: new Set(), w: 0 }; vmap.set(k, e); }
      e.ways.add(wi);
      e.w = Math.max(e.w, way.w);
    }
  });
  const junctions = [];
  for (const e of vmap.values()) {
    if (e.ways.size >= 2) junctions.push({ x: e.x, z: e.z, r: e.w * 0.55, w: e.w });
  }
  const junctionAt = new Map();
  for (const j of junctions) {
    for (const k of [...vmap.keys()]) {
      const e = vmap.get(k);
      if (e && Math.hypot(e.x - j.x, e.z - j.z) < 1) junctionAt.set(k, j);
    }
  }

  /* ---------------- 3. 道路走廊索引（供其它模块避让） ---------------- */
  const corridor = new Map();
  const ckey = (cx, cz) => `${cx}|${cz}`;
  const segs = [];
  for (const way of ways) {
    for (let i = 1; i < way.pts.length; i++) {
      const [x1, z1] = way.pts[i - 1];
      const [x2, z2] = way.pts[i];
      segs.push({ x1, z1, x2, z2, r: way.half + 4 });
    }
  }
  for (const s of segs) {
    const minx = Math.min(s.x1, s.x2), maxx = Math.max(s.x1, s.x2);
    const minz = Math.min(s.z1, s.z2), maxz = Math.max(s.z1, s.z2);
    for (let cx = Math.floor(minx / CELL); cx <= Math.floor(maxx / CELL); cx++) {
      for (let cz = Math.floor(minz / CELL); cz <= Math.floor(maxz / CELL); cz++) {
        const k = ckey(cx, cz);
        if (!corridor.has(k)) corridor.set(k, []);
        corridor.get(k).push(s);
      }
    }
  }
  const segDist = (px, pz, s) => {
    const dx = s.x2 - s.x1, dz = s.z2 - s.z1;
    const L2 = dx * dx + dz * dz || 1;
    let t = ((px - s.x1) * dx + (pz - s.z1) * dz) / L2;
    t = t < 0 ? 0 : t > 1 ? 1 : t;
    return Math.hypot(px - (s.x1 + dx * t), pz - (s.z1 + dz * t));
  };
  /** true = 该点半径 r 内没有真实道路（L2 可以放东西） */
  const isFree = (px, pz, r = 0) => {
    const cx = Math.floor(px / CELL), cz = Math.floor(pz / CELL);
    for (let dx = -1; dx <= 1; dx++) {
      for (let dz = -1; dz <= 1; dz++) {
        const bucket = corridor.get(ckey(cx + dx, cz + dz));
        if (!bucket) continue;
        for (const s of bucket) if (segDist(px, pz, s) < s.r + r) return false;
      }
    }
    return true;
  };
  /** 到最近道路中心线的距离（∞ 表示附近没有） */
  const roadDist = (px, pz) => {
    const cx = Math.floor(px / CELL), cz = Math.floor(pz / CELL);
    let best = Infinity;
    for (let dx = -2; dx <= 2; dx++) {
      for (let dz = -2; dz <= 2; dz++) {
        const bucket = corridor.get(ckey(cx + dx, cz + dz));
        if (!bucket) continue;
        for (const s of bucket) best = Math.min(best, segDist(px, pz, s));
      }
    }
    return best;
  };
  ctx.roadIndex = { isFree, roadDist, segs, junctions, ways };

  /* ---------------- 4. 路面 / 路缘 / 车道线 几何 ---------------- */
  const surfPos = [], surfCol = [], surfNor = [];
  const curbPos = [];    // 路缘：带状三角形（不再用 1px 线）
  const lanePos = [];
  const cSurfA = new THREE.Color(0x152234), cSurfB = new THREE.Color(0x101d2d);
  const up = [0, 1, 0];

  const pushTri = (a, b, c, col) => {
    surfPos.push(a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2]);
    for (let i = 0; i < 3; i++) { surfNor.push(0, 1, 0); surfCol.push(col.r, col.g, col.b); }
  };

  /** 一条 polyline → 带宽度的带状网格（miter 接头），端点按 junction 裁断 */
  const ribbon = (pts, half, y, col, trimStart = 0, trimEnd = 0, curbFrac = 0.06) => {
    const L = [], R = [];
    const n = pts.length;
    for (let i = 0; i < n; i++) {
      const [x, z] = pts[i];
      const [px, pz] = i > 0 ? pts[i - 1] : pts[i];
      const [nx, nz] = i < n - 1 ? pts[i + 1] : pts[i];
      let dx1 = x - px, dz1 = z - pz, dx2 = nx - x, dz2 = nz - z;
      if (i === 0) { dx1 = dx2; dz1 = dz2; }
      if (i === n - 1) { dx2 = dx1; dz2 = dz1; }
      const l1 = Math.hypot(dx1, dz1) || 1, l2 = Math.hypot(dx2, dz2) || 1;
      dx1 /= l1; dz1 /= l1; dx2 /= l2; dz2 /= l2;
      let mx = -dz1 - dz2, mz = dx1 + dx2;           // 两侧法线相加
      const ml = Math.hypot(mx, mz) || 1;
      mx /= ml; mz /= ml;
      const dot = Math.abs(mx * -dz1 + mz * dx1) || 0.35;
      const sc = Math.min(2.2, 1 / Math.max(0.35, dot));
      L.push([x + mx * half * sc, y, z + mz * half * sc]);
      R.push([x - mx * half * sc, y, z - mz * half * sc]);
    }
    // 端点裁断：把首尾顶点沿切线收回
    const shrink = (pair, i, j, d) => {
      const ax = pair[i][0], az = pair[i][2], bx = pair[j][0], bz = pair[j][2];
      const len = Math.hypot(bx - ax, bz - az) || 1;
      const t = Math.min(0.9, d / len);
      return [ax + (bx - ax) * t, y, az + (bz - az) * t];
    };
    if (trimStart > 0) { L[0] = shrink(L, 0, 1, trimStart); R[0] = shrink(R, 0, 1, trimStart); }
    if (trimEnd > 0) { const i = n - 1; L[i] = shrink(L, i, i - 1, trimEnd); R[i] = shrink(R, i, i - 1, trimEnd); }

    const lerpP = (A, B, u) => [A[0] + (B[0] - A[0]) * u, A[1] + (B[1] - A[1]) * u, A[2] + (B[2] - A[2]) * u];
    for (let i = 1; i < n; i++) {
      // 两个三角形组成一段路面（法线显式朝上，材质双面渲染）
      pushTri(L[i - 1], R[i - 1], R[i], col);
      pushTri(L[i - 1], R[i], L[i], col);

      // 双侧路缘：按米计宽（主干 ~3.3m、次干 ~2.0m、支路 ~1.2m），避免亚像素变成虚线
      const cy = y + 1.8;
      const u0 = 1 - curbFrac;
      for (const side of [1, -1]) {
        const A0 = side > 0 ? L[i - 1] : R[i - 1];
        const A1 = side > 0 ? R[i - 1] : L[i - 1];
        const B0 = side > 0 ? L[i] : R[i];
        const B1 = side > 0 ? R[i] : L[i];
        const u0v = u0;
        const o0 = lerpP(A1, A0, 1.0), i0 = lerpP(A1, A0, u0v);
        const o1 = lerpP(B1, B0, 1.0), i1 = lerpP(B1, B0, u0v);
        curbPos.push(o0[0], cy, o0[2], i0[0], cy, i0[2], i1[0], cy, i1[2]);
        curbPos.push(o0[0], cy, o0[2], i1[0], cy, i1[2], o1[0], cy, o1[2]);
      }
    }
    return { L, R };
  };

  const dashPush = (a, b, y) => { lanePos.push(a[0], y, a[2], b[0], y, b[2]); };

  for (const way of ways) {
    const col = way.tier.key === 'main' ? cSurfA : cSurfB;
    const y = way.tier.key === 'main' ? 2.0 : way.tier.key === 'secondary' ? 1.8 : 1.6;

    // 找到路口点，切分成若干「段间 run」，每段两端按路口半径裁断
    const runs = [];
    let cur = [];
    for (const p of way.pts) {
      const j = junctionAt.get(VK(p[0], p[1]));
      if (j) {
        if (cur.length) { cur.push([j.x, j.z]); runs.push({ pts: cur, endR: j.r }); }
        cur = [[j.x, j.z]];
      } else {
        cur.push(p);
      }
    }
    if (cur.length) runs.push({ pts: cur, endR: 0 });

    runs.forEach((run, idx) => {
      if (run.pts.length < 2) return;
      const trimS = idx > 0 ? (runs[idx - 1].endR || 0) : 0;
      const trimE = run.endR || 0;
      // 路缘宽度按米：6% 路宽，但夹在 1.2–3.5m（避免亚像素虚线）
      const curbW = Math.max(4, Math.min(6, way.w * 0.10));
      ribbon(run.pts, way.half, y, col, trimS, trimE, curbW / way.w);

      // 车道虚线：沿中心线每 14m 一段（6m 实 + 8m 空）
      if (way.tier.dash) {
        const lanes = way.tier.lanes;
        for (let li = 0; li < lanes; li++) {
          const off = lanes === 1 ? 0 : (li - (lanes - 1) / 2) * way.half * 0.55;
          let acc = 0;
          for (let i = 1; i < run.pts.length; i++) {
            const [x1, z1] = run.pts[i - 1], [x2, z2] = run.pts[i];
            const dx = x2 - x1, dz = z2 - z1;
            const len = Math.hypot(dx, dz) || 1;
            const nx = -dz / len, nz = dx / len;
            let s = 0;
            while (s < len) {
              const s2 = Math.min(len, s + 6);
              if ((acc + s) % 14 < 6) {
                dashPush([x1 + dx * (s / len) + nx * off, 0, z1 + dz * (s / len) + nz * off],
                  [x1 + dx * (s2 / len) + nx * off, 0, z1 + dz * (s2 / len) + nz * off], y + 1.4);
              }
              s = s2;
            }
            acc += len;
          }
        }
      }
    });
  }

  // 路口补丁：以路口为心的多边形圆盘，盖住各路面的接缝
  for (const j of junctions) {
    const y = 2.2;
    const seg = 14;
    for (let i = 1; i <= seg; i++) {
      const a0 = (i - 1) / seg * Math.PI * 2, a1 = i / seg * Math.PI * 2;
      pushTri([j.x, y, j.z], [j.x + Math.cos(a0) * j.r, y, j.z + Math.sin(a0) * j.r],
        [j.x + Math.cos(a1) * j.r, y, j.z + Math.sin(a1) * j.r], cSurfA);
    }
  }

  const surfGeo = new THREE.BufferGeometry();
  surfGeo.setAttribute('position', new THREE.Float32BufferAttribute(surfPos, 3));
  surfGeo.setAttribute('normal', new THREE.Float32BufferAttribute(surfNor, 3));
  surfGeo.setAttribute('color', new THREE.Float32BufferAttribute(surfCol, 3));
  // 路面用不受光材质：亮暗完全由顶点色决定，避免"没灯光就全黑"
  const surfMat = new THREE.MeshBasicMaterial({ vertexColors: true, side: THREE.DoubleSide, polygonOffset: true, polygonOffsetFactor: 1, polygonOffsetUnits: 1 });
  ctx.add(new THREE.Mesh(surfGeo, surfMat), 'roads-surface');

  const curbGeo = new THREE.BufferGeometry();
  curbGeo.setAttribute('position', new THREE.Float32BufferAttribute(curbPos, 3));
  ctx.add(new THREE.Mesh(curbGeo, new THREE.MeshBasicMaterial({
    color: 0xc29153, transparent: true, opacity: 0.45,
    blending: THREE.AdditiveBlending, depthWrite: false, side: THREE.DoubleSide,
  })), 'roads-curb');

  if (lanePos.length) {
    const laneGeo = new THREE.BufferGeometry();
    laneGeo.setAttribute('position', new THREE.Float32BufferAttribute(lanePos, 3));
    const laneMat = new THREE.LineBasicMaterial({
      color: 0xccad7a, transparent: true, opacity: 0.24, blending: THREE.AdditiveBlending, depthWrite: false,
    });
    const laneMesh = new THREE.LineSegments(laneGeo, laneMat);
    // Subpixel lane dashes create noise in the kilometer-scale overview. Reveal
    // them continuously as the camera descends to inspect individual streets.
    laneMesh.onBeforeRender = (_renderer, _scene, camera) => {
      laneMat.opacity = 0.24 * (1 - THREE.MathUtils.smoothstep(camera.position.y, 900, 2500));
    };
    ctx.add(laneMesh, 'roads-lane');
  }

  /* ---------------- 5. 高架（L2 虚构，1 座） ---------------- */
  buildViaduct(ctx, ways, junctionAt, VK);

  return { update: () => {} };
}

/** 选一条「两侧建筑最少」的主干，沿它抬高架：桥面 + 桥墩 + 护栏 */
function buildViaduct(ctx, ways, junctionAt, VK) {
  const { THREE, rng } = ctx;
  const mains = ways.filter((w) => w.tier.key === 'main');
  if (!mains.length) return;

  const len = (w) => {
    let L = 0;
    for (let i = 1; i < w.pts.length; i++) L += Math.hypot(w.pts[i][0] - w.pts[i - 1][0], w.pts[i][1] - w.pts[i - 1][1]);
    return L;
  };
  const scored = mains.map((w) => {
    let free = 0, n = 0;
    for (let i = 0; i < w.pts.length; i += 2) {
      n++;
      if (ctx.roadIndex.isFree(w.pts[i][0] + 60, w.pts[i][1], 0)) free++;
    }
    return { w, score: len(w) + free / Math.max(1, n) * 300 };
  }).sort((a, b) => b.score - a.score);
  const way = scored[0].w;

  const deckY = 46;
  const half = 11;
  const pos = [], nor = [], col = [];
  const c = new THREE.Color(0x13233a);
  const push = (a, b, cc) => {
    pos.push(a[0], a[1], a[2], b[0], b[1], b[2], cc[0], cc[1], cc[2]);
    for (let i = 0; i < 3; i++) { nor.push(0, 1, 0); col.push(c.r, c.g, c.b); }
  };
  const L = [], R = [];
  for (let i = 0; i < way.pts.length; i++) {
    const [x, z] = way.pts[i];
    const [px, pz] = i > 0 ? way.pts[i - 1] : way.pts[i];
    const [nx, nz] = i < way.pts.length - 1 ? way.pts[i + 1] : way.pts[i];
    let dx = nx - px, dz = nz - pz;
    const l = Math.hypot(dx, dz) || 1;
    dx /= l; dz /= l;
    L.push([x - dz * half, deckY, z + dx * half]);
    R.push([x + dz * half, deckY, z - dx * half]);
  }
  for (let i = 1; i < L.length; i++) { push(L[i - 1], R[i - 1], R[i]); push(L[i - 1], R[i], L[i]); }

  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3));
  geo.setAttribute('normal', new THREE.Float32BufferAttribute(nor, 3));
  geo.setAttribute('color', new THREE.Float32BufferAttribute(col, 3));
  ctx.add(new THREE.Mesh(geo, new THREE.MeshStandardMaterial({
    vertexColors: true, roughness: 0.85, metalness: 0.15,
    emissive: new THREE.Color(0x0a1a2e), emissiveIntensity: 0.7,
  })), 'viaduct-deck');

  // 桥墩：沿路每 55m 一对，放在路缘外侧
  const piers = [];
  let acc = 0;
  for (let i = 1; i < way.pts.length; i++) {
    const [x1, z1] = way.pts[i - 1], [x2, z2] = way.pts[i];
    const seg = Math.hypot(x2 - x1, z2 - z1);
    const dx = (x2 - x1) / (seg || 1), dz = (z2 - z1) / (seg || 1);
    while (acc < seg) {
      const t = acc / (seg || 1);
      const cx = x1 + (x2 - x1) * t, cz = z1 + (z2 - z1) * t;
      const nx = -dz, nz = dx;
      for (const s of [-1, 1]) piers.push({ x: cx + nx * s * (way.half + 3), z: cz + nz * s * (way.half + 3) });
      acc += 55;
    }
    acc -= seg;
  }
  const pGeo = new THREE.BoxGeometry(3.2, deckY, 3.2);
  pGeo.translate(0, deckY / 2, 0);
  const pMesh = new THREE.InstancedMesh(pGeo, new THREE.MeshStandardMaterial({
    color: 0x24405c, roughness: 0.9, metalness: 0.1,
  }), piers.length);
  const m4 = new THREE.Matrix4();
  piers.forEach((p, i) => {
    m4.makeTranslation(p.x, 0, p.z);
    pMesh.setMatrixAt(i, m4);
  });
  pMesh.instanceMatrix.needsUpdate = true;
  pMesh.frustumCulled = false;
  ctx.add(pMesh, 'viaduct-piers');

  // 护栏：桥面两侧发光边线
  const railPos = [];
  for (let i = 1; i < L.length; i++) {
    railPos.push(L[i - 1][0], deckY + 2.2, L[i - 1][2], L[i][0], deckY + 2.2, L[i][2]);
    railPos.push(R[i - 1][0], deckY + 2.2, R[i - 1][2], R[i][0], deckY + 2.2, R[i][2]);
  }
  const rGeo = new THREE.BufferGeometry();
  rGeo.setAttribute('position', new THREE.Float32BufferAttribute(railPos, 3));
  ctx.add(new THREE.LineSegments(rGeo, new THREE.LineBasicMaterial({
    color: 0x6fe0ff, transparent: true, opacity: 0.75, blending: THREE.AdditiveBlending, depthWrite: false,
  })), 'viaduct-rails');
}
