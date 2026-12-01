/** Independent demo anchors. Backend StationView has no surveyed spatial coordinates.
 * A06–A08 intentionally have no anchor. Never infer station count from geometry. */
export interface SceneAnchor {anchorName:string;position:[number,number,number];note:string}
export const stationSceneMapping:Record<string,SceneAnchor> = {
  "A01": {
    "anchorName": "储罐示意锚点",
    "position": [
      -2728.9,
      0,
      145.02
    ],
    "note": "空间位置为示意，不是监测点实测坐标"
  },
  "A02": {
    "anchorName": "排放塔示意锚点",
    "position": [
      -1840.5,
      0,
      1812.9
    ],
    "note": "空间位置为示意，不是监测点实测坐标"
  },
  "A03": {
    "anchorName": "主装置示意锚点",
    "position": [
      140.31,
      0,
      -207.29
    ],
    "note": "空间位置为示意，不是监测点实测坐标"
  },
  "A04": {
    "anchorName": "第二罐群示意锚点",
    "position": [
      1334.52,
      0,
      3104.91
    ],
    "note": "空间位置为示意，不是监测点实测坐标"
  },
  "A05": {
    "anchorName": "水务示意锚点",
    "position": [
      854.85,
      0,
      -2473.45
    ],
    "note": "空间位置为示意，不是监测点实测坐标"
  }
}
