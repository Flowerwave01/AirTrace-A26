/** Visual equipment only. OSM positions and source dimensions remain untouched.
 * Repeated parts share geometry through instancing; low detail skips this layer.
 */
export function buildIndustrialDetails(THREE, PARK, parent, detailKey) {
  if (detailKey === 'low') return { instances: 0, batches: 0 };
  const group = new THREE.Group();
  group.name = 'industrial-model-details';
  parent.add(group);
  const steel = new THREE.MeshStandardMaterial({ color: 0x7096bb, roughness: 0.48, metalness: 0.52 });
  const dark = new THREE.MeshStandardMaterial({ color: 0x1e3958, roughness: 0.8, metalness: 0.25 });
  const trim = new THREE.MeshStandardMaterial({ color: 0x9aafb9, roughness: 0.54, metalness: 0.38 });
  const cylinder = new THREE.CylinderGeometry(1, 1, 1, detailKey === 'high' ? 12 : 8);
  const ring = new THREE.TorusGeometry(1, 0.025, detailKey === 'high' ? 6 : 5, detailKey === 'high' ? 48 : 32);
  ring.rotateX(Math.PI / 2);
  const batches = new Map();
  const v = new THREE.Vector3(), q = new THREE.Quaternion(), scale = new THREE.Vector3(), matrix = new THREE.Matrix4();
  const up = new THREE.Vector3(0, 1, 0);
  const put = (key, geo, mat, x, y, z, sx, sy, sz, quat = null) => {
    if (![x,y,z,sx,sy,sz].every(Number.isFinite) || Math.min(sx,sy,sz) <= 0) return;
    if (!batches.has(key)) batches.set(key, { geo, mat, transforms: [] });
    matrix.compose(v.set(x, y, z), quat ?? q.identity(), scale.set(sx, sy, sz));
    batches.get(key).transforms.push(matrix.clone());
  };
  const rod = (key, a, b, radius, mat = steel) => {
    const delta = new THREE.Vector3().subVectors(b, a);
    const length = delta.length();
    if (length < 0.01) return;
    const center = new THREE.Vector3().addVectors(a, b).multiplyScalar(0.5);
    const rotation = new THREE.Quaternion().setFromUnitVectors(up, delta.normalize());
    put(key, cylinder, mat, center.x, center.y, center.z, radius, length, radius, rotation);
  };
  let tankCount = 0;
  for (const [i, t] of (PARK.tanks ?? []).entries()) {
    const r = t.r * 1.8, h = 80 + i % 11;
    // Plinth, welded shell bands, top walkway and a raised safety handrail.
    put('tank-plinth', cylinder, dark, t.x, 2, t.z, r * 1.06, 4, r * 1.06);
    for (const y of [h * 0.32, h * 0.66, h + 0.5, h + 4.2]) {
      put('tank-rings', ring, steel, t.x, y, t.z, r * 1.015, 1.25, r * 1.015);
    }
    const segments = detailKey === 'high' ? 20 : 12;
    for (let k = 0; k < segments; k++) {
      const a = k / segments * Math.PI * 2;
      put('tank-posts', cylinder, steel, t.x + Math.cos(a)*r*1.015, h+2.1, t.z+Math.sin(a)*r*1.015, .48, 4.2, .48);
    }
    // Roof hatch and vent sit on the conical roof rather than floating above it.
    put('tank-hatches', cylinder, dark, t.x, h + r * .14 + .8, t.z, Math.min(3.8, r*.18), 1.6, Math.min(3.8, r*.18));
    put('tank-vents', cylinder, trim, t.x+r*.32, h+r*.10+2, t.z, 1.3, 5, 1.3);
    // A vertical access ladder stays inside the tank's existing footprint.
    const angle = i * 2.39996, nx = Math.cos(angle), nz = Math.sin(angle);
    const tx = -nz, tz = nx, radius = r * .975;
    for (const side of [-1,1]) {
      put('tank-posts', cylinder, steel, t.x+nx*radius+tx*side*1.2, h*.5, t.z+nz*radius+tz*side*1.2, .38, h, .38);
    }
    for (let y = 4; y < h; y += 4.5) {
      rod('ladder-rungs', new THREE.Vector3(t.x+nx*radius-tx*1.2,y,t.z+nz*radius-tz*1.2), new THREE.Vector3(t.x+nx*radius+tx*1.2,y,t.z+nz*radius+tz*1.2), .3);
    }
    tankCount++;
  }
  // Chimney service platforms and structural braces emphasize industrial silhouettes.
  for (const c of PARK.chimneys ?? []) {
    const h = Math.min(520, Math.max(60, 26*Math.pow(Math.max(1,c.h),.68)));
    const r = c.r * 1.6;
    for (const fraction of [.3,.62,.88]) {
      const y = h*fraction;
      put('chimney-platforms', ring, trim, c.x,y,c.z,r*1.35,2.4,r*1.35);
      put('chimney-rails', ring, steel, c.x,y+4,c.z,r*1.35,1.2,r*1.35);
    }
  }
  let instances=0;
  for(const [name,batch] of batches) {
    const mesh=new THREE.InstancedMesh(batch.geo,batch.mat,batch.transforms.length);
    mesh.name=name;
    batch.transforms.forEach((m,i)=>mesh.setMatrixAt(i,m));
    mesh.instanceMatrix.needsUpdate=true;
    // Fine handrails do not need a kilometer-scale shadow map.
    mesh.castShadow = /plinth|bases|housings/.test(name);
    mesh.receiveShadow = true;
    mesh.computeBoundingSphere();
    group.add(mesh);
    instances+=batch.transforms.length;
  }
  return { instances, batches: batches.size, tanks: tankCount };
}
