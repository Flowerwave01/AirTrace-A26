/**
 * js/l2/equipment.js —— P3 装置细节（L2 虚构）
 *
 *  - 管廊：沿主干道路侧、每 ~70m 一榀（立柱 + 横梁 + 管道），落在路面之外
 *  - 罐区：围堰（四面矮墙）+ 罐顶盘梯 + 罐间连接管
 *  - 火炬塔架：在最高烟囱旁加一圈塔架（远景级 ≥15m）
 *
 * 全部走 ctx.pushBox / ctx.pushQuad 并入现有大几何；落地部件都先做「不压真实道路」检测。
 */

export function build(ctx) {
  const { THREE, PARK, rng, detail } = ctx;
  const cSteel = new THREE.Color(0x6d8ea8);
  const cPipe = new THREE.Color(0x9fb2c4);
  const cWall = new THREE.Color(0x3c566e);
  const dm = Math.min(1, detail);   // 地面点缀密度封顶：盒体预算 ≤2000
  const free = (x, z, r) => (ctx.roadIndex ? ctx.roadIndex.isFree(x, z, r) : true);

  /* ---------------- 管廊（沿主干道侧） ---------------- */
  const ways = (ctx.roadIndex?.ways ?? []).filter((w) => w.tier.key === 'main');
  let racks = 0;
  for (const way of ways) {
    const pts = way.pts;
    const off = way.half + 12;
    let acc = 0;
    for (let i = 1; i < pts.length; i++) {
      const [x1, z1] = pts[i - 1], [x2, z2] = pts[i];
      const seg = Math.hypot(x2 - x1, z2 - z1);
      const ux = (x2 - x1) / (seg || 1), uz = (z2 - z1) / (seg || 1);
      const nx = -uz, nz = ux;
      while (acc < seg) {
        const t = acc / (seg || 1);
        const bx = x1 + (x2 - x1) * t, bz = z1 + (z2 - z1) * t;
        const px = bx + nx * off, pz = bz + nz * off;
        if (free(px, pz, 8)) {
          const rackH = rng.range(16, 26);          // 远景级：≥15m
          const rotY = -Math.atan2(uz, ux);
          // 两根立柱（逐根检查，避免横跨路口时压到另一条路）
          for (const s of [-1, 1]) {
            const cx2 = px + ux * s * 6, cz2 = pz + uz * s * 6;
            if (!free(cx2, cz2, 1.5)) continue;
            ctx.pushBox({
              x: cx2, y: 0, z: cz2,
              w: 1.1, h: rackH, d: 1.1, rotY, color: cSteel, capColor: cSteel, uvScale: 0.2,
            });
          }
          // 横梁
          ctx.pushBox({
            x: px, y: rackH - 1.2, z: pz, w: 14, h: 1.0, d: 1.4,
            rotY, color: cSteel, capColor: cSteel, uvScale: 0.2,
          });
          // 管道（1 根，略高于横梁）
          for (let k = 0; k < 1; k++) {
            ctx.pushBox({
              x: px + nx * (k - 1) * 1.6, y: rackH + 0.4, z: pz + nz * (k - 1) * 1.6,
              w: 14, h: 0.7, d: 0.7, rotY, color: cPipe, capColor: cPipe, uvScale: 0.3,
            });
          }
          racks++;
        }
        acc += 200 / Math.max(0.5, dm);
      }
      acc -= seg;
    }
  }

  /* ---------------- 罐区：围堰 + 盘梯 + 连接管 ---------------- */
  const tanks = PARK.tanks ?? [];
  for (let ti = 0; ti < tanks.length; ti++) {
    const t = tanks[ti];
    const R = t.r * 1.8;              // buildParkTanks 里半径 ×1.8
    const H = 80 + (ti % 11);         // 与渲染高度一致
    // 围堰：两道矮墙（半径外扩 6m），逐面检查不要压路
    const bundR = R + 6;
    for (let k = 0; k < 2; k++) {
      const ang = (k / 2) * Math.PI * 2;
      const wx = t.x + Math.cos(ang) * bundR, wz = t.z + Math.sin(ang) * bundR;
      if (!free(wx, wz, bundR * 0.68)) continue;
      ctx.pushBox({
        x: wx, y: 0, z: wz,
        w: bundR * 1.3, h: 1.8, d: 0.8, rotY: -ang, color: cWall, capColor: cWall, uvScale: 0.3,
      });
    }
    // 盘梯：罐壁外侧 3 段折线箱（首段抬离地面，避免压到路边）
    if (detail > 0.5) {
      for (let s = 0; s < 1; s++) {
        const ang = s * 0.5 + ti * 0.7;
        const sx = t.x + Math.cos(ang) * (R + 0.8);
        const sz = t.z + Math.sin(ang) * (R + 0.8);
        if (!free(sx, sz, 1.5)) continue;
        ctx.pushBox({
          x: sx, y: 2 + (H / 3) * s, z: sz,
          w: 1.2, h: 1.0, d: 5.5, rotY: -ang, color: cPipe, capColor: cPipe, uvScale: 0.3,
        });
      }
    }
    // 罐间连接管：连到下一个罐
    if (detail > 0.5 && ti + 1 < tanks.length) {
      const t2 = tanks[ti + 1];
      const d = Math.hypot(t2.x - t.x, t2.z - t.z);
      if (d < 120 && d > 1) {
        const mx = (t.x + t2.x) / 2, mz = (t.z + t2.z) / 2;
        ctx.pushBox({
          x: mx, y: 6, z: mz, w: d, h: 1.2, d: 1.2,
          rotY: -Math.atan2(t2.z - t.z, t2.x - t.x), color: cPipe, capColor: cPipe, uvScale: 0.3,
        });
      }
    }
  }

  /* ---------------- 火炬塔架（最高烟囱旁，远景级） ---------------- */
  const chim = [...(PARK.chimneys ?? [])].sort((a, b) => b.h - a.h)[0];
  if (chim && detail > 0.5) {
    const base = chim.h * 4.2;                       // 与烟囱夸张后的量级对齐
    for (let k = 0; k < 4; k++) {
      const ang = (k / 4) * Math.PI * 2;
      ctx.pushBox({
        x: chim.x + Math.cos(ang) * 5, y: 0, z: chim.z + Math.sin(ang) * 5,
        w: 1.0, h: base * 0.9, d: 1.0, rotY: 0, color: cSteel, capColor: cSteel, uvScale: 0.3,
      });
    }
    for (let k = 1; k <= 3; k++) {
      ctx.pushBox({
        x: chim.x, y: base * 0.9 * (k / 4), z: chim.z,
        w: 12, h: 0.8, d: 12, rotY: 0, color: cSteel, capColor: cSteel, uvScale: 0.3,
      });
    }
  }
}
