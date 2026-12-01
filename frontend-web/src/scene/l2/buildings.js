/** Clean rooftops in every detail profile. Perimeter coping stays in main.js;
 * tank and chimney structures remain in their dedicated module. */
export function build(ctx) {
  ctx.stat.roofUnits = 0;
  ctx.stat.roofList = [];
}
