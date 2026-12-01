/**
 * js/l2/rng.js —— 固定 seed 的伪随机（mulberry32）
 *
 * 所有 L2 虚构细节（裙房、屋顶设备、栏杆、管廊、车道虚线…）都必须走这里，
 * 保证同一份数据 + 同一个 seed ⇒ 完全相同的画面，方便做像素/性能验收与回归。
 */

export function mulberry32(seed) {
  let a = seed >>> 0;
  return function rand() {
    a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** 常用封装：区间 / 整数 / 概率 / 取样 */
export function makeRng(seed) {
  const rand = mulberry32(seed);
  const api = {
    next: rand,
    range: (a, b) => a + rand() * (b - a),
    int: (a, b) => Math.floor(a + rand() * (b - a + 1)),
    chance: (p) => rand() < p,
    pick: (arr) => arr[Math.floor(rand() * arr.length) % arr.length],
    /** 以 1 为中心、±spread 的抖动 */
    jitter: (spread = 0.1) => 1 + (rand() * 2 - 1) * spread,
  };
  return api;
}
