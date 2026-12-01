/**
 * js/l2/env.js —— P4 环境细节（L2 虚构）
 *
 *  - 路灯：沿主干/次干两侧，每 ~85m 一根（灯杆 + 发光灯头），落在路面之外
 *  - 地面设施：在道路外的空地里放少量堆场/集装箱/管材堆（远景级），增加"工业感"
 *  - 全部并入现有大几何，不新增 draw call
 */

export function build(ctx) {
  const { THREE, PARK, rng, detail } = ctx;
  const cPole = new THREE.Color(0x5f7d95);
  const cLamp = new THREE.Color(0xffd18a);
  const cBox = new THREE.Color(0x4a5f74);
  const cBox2 = new THREE.Color(0x6a7d8f);
  const dm = Math.min(1, detail);   // 地面点缀密度封顶：盒体预算 ≤2000
  const free = (x, z, r) => (ctx.roadIndex ? ctx.roadIndex.isFree(x, z, r) : true);

  /* ---------------- 路灯 ---------------- */
  const ways = (ctx.roadIndex?.ways ?? []).filter((w) => w.tier.key !== 'service');
  let lamps = 0;
  for (const way of ways) {
    const step = 260 / Math.max(0.5, dm);
    const off = way.half + 9;
    let acc = 0;
    for (let i = 1; i < way.pts.length; i++) {
      const [x1, z1] = way.pts[i - 1], [x2, z2] = way.pts[i];
      const seg = Math.hypot(x2 - x1, z2 - z1);
      const ux = (x2 - x1) / (seg || 1), uz = (z2 - z1) / (seg || 1);
      const nx = -uz, nz = ux;
      while (acc < seg) {
        const t = acc / (seg || 1);
        const side = lamps % 2 === 0 ? 1 : -1;
        const px = x1 + (x2 - x1) * t + nx * off * side;
        const pz = z1 + (z2 - z1) * t + nz * off * side;
        if (free(px, pz, 2)) {
          const H = rng.range(9, 12);
          ctx.pushBox({
            x: px, y: 0, z: pz, w: 0.5, h: H, d: 0.5,
            rotY: 0, color: cPole, capColor: cPole, uvScale: 0.3,
          });
          ctx.pushBox({
            x: px, y: H, z: pz, w: 2.2, h: 0.5, d: 1.0,
            rotY: -Math.atan2(uz, ux), color: cLamp, capColor: cLamp, uvScale: 0.3,
          });
          lamps++;
        }
        acc += step;
      }
      acc -= seg;
    }
  }

  /* ---------------- 空地堆场（集装箱 / 管材堆） ---------------- */
  const EXT = ctx.EXT;
  const target = Math.round(80 * dm);
  let placed = 0, guard = 0;
  while (placed < target && guard++ < target * 8) {
    const x = EXT.cx + rng.range(-EXT.w * 0.45, EXT.w * 0.45);
    const z = EXT.cz + rng.range(-EXT.d * 0.45, EXT.d * 0.45);
    if (!free(x, z, 14)) continue;
    const w = rng.range(6, 16), d = rng.range(4, 12);
    const h = rng.range(2.5, 6.5);
    ctx.pushBox({
      x, y: 0, z, w, h, d,
      rotY: rng.range(0, Math.PI), color: rng.chance(0.5) ? cBox : cBox2,
      capColor: cBox, uvScale: 0.2,
    });
    placed++;
  }
}
