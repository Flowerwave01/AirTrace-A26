/** Presentation heights only; source h/hVis and all map coordinates stay intact. */
export function createBuildingHeights(buildings) {
  const originalHeight = b => Math.max(2, b.hVis ?? b.h);
  const landmarkBuildings = new Set([...buildings]
    .sort((a, b) => originalHeight(b) - originalHeight(a)).slice(0, 15));
  const heights = new Map();
  const factors = [];
  const ratios = [];
  let reduced = 0;
  for (const b of buildings) {
    // Stable footprint selection, independent of reload and detail profile.
    let hash = 2166136261;
    for (const value of b.rings?.[0] ?? []) {
      hash = Math.imul(hash ^ Math.round(value * 10), 16777619) >>> 0;
    }
    const original = originalHeight(b);
    let height = original;
    if (!landmarkBuildings.has(b) && hash % 100 < 40) {
      const factor = 0.65 + ((hash >>> 8) % 4) * 0.05;
      height = Math.max(45, original * factor);
      if (height < original) { reduced++; factors.push(height / original); }
    }
    heights.set(b, height);
    ratios.push(height / Math.max(1, b.h));
  }
  ratios.sort((a, b) => a - b);
  return {
    heights,
    stats: {
      total: buildings.length, reduced, retained: buildings.length - reduced,
      reductionMinPercent: factors.length ? Math.round((1 - Math.max(...factors)) * 100) : 0,
      reductionMaxPercent: factors.length ? Math.round((1 - Math.min(...factors)) * 100) : 0,
      medianRatio: Number((ratios[Math.floor(ratios.length / 2)] ?? 1).toFixed(1)),
      maxRatio: Number((Math.max(1, ...ratios)).toFixed(1)),
    },
  };
}
