// Renders the 1024 App Store icon from prototype/source/art.js, with the recipe of prototype/source/icons.cjs
// (full-bleed opaque square; Apple masks the corners). Run from app/: node tools/render-app-icon.cjs
'use strict';
const fs = require('node:fs'), path = require('node:path');
const { chromium } = require('playwright');
const art = fs.readFileSync(path.join(__dirname, '../../prototype/source/art.js'), 'utf8');
const tik = new Function(art + ';return tik')();
const size = 1024;
const html = `<!doctype html><meta charset="utf-8"><style>html,body{margin:0;width:${size}px;height:${size}px;overflow:hidden}
.icon{width:${size}px;height:${size}px;display:grid;place-items:center;background:radial-gradient(90% 90% at 50% 38%,#7A80F5 0%,#4F55DF 58%,#3F44C8 100%)}
.icon svg{width:74%;height:74%;filter:drop-shadow(0 ${size * .03}px ${size * .04}px rgba(20,22,90,.35))}</style><div class="icon">${tik(true)}</div>`;
(async () => {
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: size, height: size }, deviceScaleFactor: 1 });
  await p.setContent(html);
  await p.waitForTimeout(300);
  const out = path.join(__dirname, '../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png');
  await p.screenshot({ path: out, omitBackground: false });
  await b.close();
  console.log(out);
})();
