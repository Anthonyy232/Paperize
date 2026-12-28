const fs = require('fs');
const path = require('path');
const { launch, fonts, paperizeCheckout, sheets, render } = require('../lib.cjs');

const file = path.join(__dirname, 'highlights.json');
const highlights = JSON.parse(fs.readFileSync(file, 'utf8'));
const [checkout, tag, highlight] = process.argv.slice(2);
const paperize = paperizeCheckout(checkout);
if (tag !== undefined && (!/^[\w.-]+$/.test(tag) || !highlight?.trim())) {
  throw new Error('Pass a release tag and a nonempty headline');
}
if (tag) highlights[tag] = highlight;
const esc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;');

const html = ([number, pre], text) => `<!doctype html><meta charset="utf-8">${fonts}
<style>
  html, body { margin: 0; }
  body { position: relative; width: 1280px; height: 640px; overflow: hidden; background: #ffd9e2; color: #1c0f13; font-family: Figtree, system-ui, sans-serif; }
  .brand { position: absolute; left: 80px; top: 64px; display: flex; align-items: center; gap: 12px; font-size: 26px; font-weight: 700; letter-spacing: -0.02em; }
  .brand svg { width: 40px; height: 40px; }
  .copy { position: absolute; left: 80px; bottom: 68px; width: 550px; font-weight: 600; letter-spacing: -0.035em; }
  .version { font-size: 144px; line-height: 1; letter-spacing: -0.05em; }
  .pre { margin-left: 14px; font-size: 64px; }
  .highlight { margin-top: 18px; font-size: 46px; line-height: 1.08; color: #c2255c; text-wrap: balance; }
  .mark { position: absolute; right: -40px; top: 30px; width: 640px; height: 640px; }
</style>
<div class="brand">${sheets(paperize, '24 28 60 56')}Paperize</div>
<div class="copy"><div class="version">${number}${pre ? `<span class="pre">${pre}</span>` : ''}</div><div class="highlight">${esc(text)}</div></div>
${sheets(paperize, '24 28 60 56', 'class="mark"')}`;

(async () => {
  const browser = await launch();
  for (const t of tag ? [tag] : Object.keys(highlights)) {
    await render(browser, html(t.slice(1).split('-'), highlights[t]), path.join(__dirname, `${t}.png`), { width: 1280, height: 640, scale: 2 });
  }
  await browser.close();
  if (tag) fs.writeFileSync(file, JSON.stringify(highlights, null, 2) + '\n');
})();
