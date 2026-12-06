// node readme/build.cjs <paperize checkout> : README hero and feature panels, site screenshots and store listing art, from readme/inputs/
const fs = require('fs');
const path = require('path');
const { launch, fonts, paperizeCheckout, icon, render } = require('../lib.cjs');

const paperize = paperizeCheckout(process.argv[2]);
const inputs = path.join(__dirname, 'inputs');
const out = dir => path.join(paperize, dir);
const shot = name => 'data:image/png;base64,' + fs.readFileSync(path.join(inputs, `${name}.png`)).toString('base64');
const logo = (tile = '#ffd9e2') => 'data:image/svg+xml;base64,' + Buffer.from(icon(paperize)
  .replace('viewBox="0 0 108 108"', 'viewBox="16 16 76 76"').replace('fill="#ffd9e2"', `fill="${tile}"`)).toString('base64');

const base = dark => `<!doctype html><meta charset="utf-8">${fonts}
<style>
  :root { --bg: ${dark ? '#171012' : '#fff8f9'}; --ink: ${dark ? '#f1dee2' : '#1c0f13'}; --muted: ${dark ? '#b9a0a6' : '#6a5158'}; --accent: ${dark ? '#ff8fb0' : '#c2255c'};
    --wash: ${dark
      ? 'radial-gradient(58% 70% at 12% 8%, #92264f, transparent 75%), radial-gradient(42% 42% at 82% 105%, #a01e4e, transparent 75%), #4a1029'
      : 'radial-gradient(58% 70% at 12% 8%, #ffe9ee, transparent 75%), radial-gradient(42% 42% at 82% 105%, #f2a0ba, transparent 75%), #ffd9e2'}; }
  * { box-sizing: border-box; }
  html, body { margin: 0; background: transparent; }
  body { width: 1280px; overflow: hidden; color: var(--ink); font-family: system-ui, sans-serif; }
  .card { position: relative; width: 1280px; overflow: hidden; border-radius: 28px; background: var(--bg); }
  .serif { font-family: 'Instrument Serif', Georgia, serif; font-weight: 400; letter-spacing: -0.01em; }
  .serif i { color: var(--accent); }
  .stage { position: relative; overflow: hidden; background: var(--wash); }
  .phone { position: absolute; background: #0d0709; box-shadow: 0 24px 56px -16px #0008; }
  .phone img { display: block; width: 100%; }
</style>`;

// A whole phone `h` px tall, its frame and corners in proportion; the screens are 1080x2400.
const phoneWidth = h => (h - h * 0.032) * 0.45 + h * 0.032;
const phone = (name, x, y, h) => {
  const bezel = h * 0.016, w = phoneWidth(h);
  return `<div class="phone" style="left: ${x}px; top: ${y}px; width: ${w}px; padding: ${bezel}px; border-radius: ${h * 0.07}px">`
    + `<img src="${shot(name)}" style="border-radius: ${h * 0.07 - bezel}px"></div>`;
};
// Phones `h` tall, side by side with a `gap`, centred in a `width` x `height` box.
const row = (names, width, height, h, gap = 40) => {
  const w = phoneWidth(h), left = (width - names.length * w - (names.length - 1) * gap) / 2;
  return names.map((name, i) => phone(name, left + i * (w + gap), (height - h) / 2, h)).join('');
};

// Hero and social preview: headline, then the wallpaper tab between the library and the effects.
const heroCard = (dark, { height, radius, stage, phones }) => {
  const [front, side] = dark ? ['dark', 'light'] : ['light', 'dark'];
  return `${base(dark)}<style>
  .card { height: ${height}px; border-radius: ${radius}px; text-align: center; }
  .brand { display: inline-flex; align-items: center; gap: 10px; margin-top: 48px; font-size: 22px; font-weight: 700; letter-spacing: -0.02em; }
  .brand img { width: 30px; height: 30px; border-radius: 7px; }
  h1 { margin: 30px 0 0; font-size: 116px; line-height: 0.98; }
  p { margin: 22px auto 0; max-width: 560px; text-wrap: balance; font-size: 20px; line-height: 1.45; color: var(--muted); }
  .stage { position: absolute; left: 28px; right: 28px; bottom: 28px; height: ${stage}px; border-radius: 20px; }
</style>
<div class="card">
  <div class="brand"><img src="${logo()}">Paperize</div>
  <h1 class="serif">a fresh wallpaper,<br><i>right on time</i></h1>
  <p>Pick your albums and an interval. Paperize changes your home and lock screen for you.</p>
  <div class="stage">${row([`${side}-library`, `${front}-home`, `${side}-effects`], 1224, stage, phones, 72)}</div>
</div>`;
};
const hero = dark => heroCard(dark, { height: 1064, radius: 28, stage: 568, phones: 488 });

// Social preview 1280x640: the headline beside two phones, square corners.
const social = `${base(false)}<style>
  .card { height: 640px; border-radius: 0; display: grid; grid-template-columns: 1fr 612px; }
  .copy { padding: 0 40px 0 72px; display: flex; flex-direction: column; justify-content: center; }
  .brand { display: flex; align-items: center; gap: 10px; font-size: 22px; font-weight: 700; letter-spacing: -0.02em; }
  .brand img { width: 30px; height: 30px; border-radius: 7px; }
  h1 { margin: 26px 0 0; font-size: 88px; line-height: 0.98; }
  .stage { margin: 28px 28px 28px 0; border-radius: 20px; }
</style>
<div class="card">
  <div class="copy"><div class="brand"><img src="${logo()}">Paperize</div><h1 class="serif">a fresh wallpaper,<br><i>right on time</i></h1></div>
  <div class="stage">${row(['light-home', 'light-library'], 584, 584, 504)}</div>
</div>`;

// Store feature graphic 1024x500: the headline beside two phones on the flat brand colour.
const featureGraphic = `${base(false)}<style>
  body { position: relative; width: 1024px; height: 500px; background: #ffd9e2; }
  .brand { position: absolute; left: 56px; top: 150px; display: flex; align-items: center; gap: 12px; font-size: 24px; font-weight: 700; letter-spacing: -0.02em; }
  .brand img { width: 36px; height: 36px; border-radius: 8px; }
  h1 { position: absolute; left: 56px; top: 206px; margin: 0; font-size: 66px; line-height: 0.98; }
  .phones { position: absolute; left: 520px; top: 0; width: 464px; height: 500px; }
</style>
<div class="brand"><img src="${logo('#fff8f9')}">Paperize</div>
<h1 class="serif">a fresh wallpaper,<br><i>right on time</i></h1>
<div class="phones">${row(['light-home', 'light-library'], 464, 500, 420)}</div>`;

const feature = (dark, n, title, text, names) => `${base(dark)}<style>
  .card { height: 560px; display: grid; grid-template-columns: 1fr 640px; }
  .copy { padding: 0 56px 0 72px; display: flex; flex-direction: column; justify-content: center; }
  .num { font: 500 15px ui-monospace, 'Cascadia Code', monospace; color: var(--muted); }
  h2 { margin: 14px 0 0; font-size: 64px; line-height: 1.02; }
  p { margin: 20px 0 0; font-size: 19px; line-height: 1.55; color: var(--muted); }
  .stage { margin: 28px 28px 28px 0; border-radius: 20px; }
</style>
<div class="card">
  <div class="copy"><div class="num">${n}</div><h2 class="serif">${title}</h2><p>${text}</p></div>
  <div class="stage">${row(names, 612, 504, 424)}</div>
</div>`;

const features = scheme => {
  const dark = scheme === 'dark';
  return {
    'feature-albums': feature(dark, '01', 'Albums, <i>on rotation</i>', 'Build albums from single images or whole folders. Folders pick up new files on their own.',
      [`${scheme}-library`, `${scheme}-album`]),
    'feature-schedule': feature(dark, '02', 'Home and lock,<br><i>your call</i>', 'Give each screen its own album and interval, or keep them together. Change on a schedule, in order or shuffled.',
      [`${scheme}-home`, `${scheme}-schedule`]),
    'feature-effects': feature(dark, '03', 'Effects, <i>to taste</i>', 'Blur, dim, vignette or grayscale each screen separately, and choose how images scale to fit.',
      [`${scheme}-scaling`, `${scheme}-effects`]),
  };
};

// Store screenshots: the capture in a phone frame on a flat brand background, 108 px clear on every side.
const store = (name, dark) => `<!doctype html><meta charset="utf-8"><style>
  body { margin: 0; width: 1252px; height: 2486px; background: ${dark ? '#4a1029' : '#ffd9e2'}; }
  div { position: absolute; left: 108px; top: 108px; width: 1036px; border: 13px solid #0d0709; border-radius: 77px; background: #0d0709; }
  img { display: block; width: 100%; border-radius: 64px; }
</style><div><img src="${shot(name)}"></div>`;

// Site screenshots: the captures at 720x1600, as WebP.
async function webp(browser, name, file) {
  const page = await browser.newPage();
  const data = await page.evaluate(async src => {
    const img = new Image(); img.src = src; await img.decode();
    const canvas = Object.assign(document.createElement('canvas'), { width: 720, height: 1600 });
    const g = canvas.getContext('2d'); g.imageSmoothingQuality = 'high'; g.drawImage(img, 0, 0, 720, 1600);
    return canvas.toDataURL('image/webp', 0.85);
  }, shot(name));
  fs.writeFileSync(file, Buffer.from(data.split(',')[1], 'base64'));
  await page.close();
}

(async () => {
  const browser = await launch();
  for (const scheme of ['light', 'dark']) {
    await render(browser, hero(scheme === 'dark'), out(`.github/readme/hero-${scheme}.png`), { width: 1280, height: 1064, scale: 1.6, transparent: true });
    for (const [name, html] of Object.entries(features(scheme))) {
      await render(browser, html, out(`.github/readme/${name}-${scheme}.png`), { width: 1280, height: 560, scale: 1.6, transparent: true });
    }
    for (const name of ['home', 'library', 'album', 'schedule', 'scaling', 'effects']) await webp(browser, `${scheme}-${name}`, out(`site/img/${scheme}-${name}.webp`));
  }
  const listing = out('metadata/en-US/images');
  for (const [i, name] of ['light-home', 'light-albums', 'light-scaling', 'light-album', 'dark-home'].entries()) {
    await render(browser, store(name, name.startsWith('dark')), path.join(listing, `phoneScreenshots/${i + 1}.png`), { width: 1252, height: 2486 });
  }
  await render(browser, featureGraphic, path.join(listing, 'featureGraphic.png'), { width: 1024, height: 500 });
  await render(browser, `<body style="margin:0">${icon(paperize).replace('viewBox="0 0 108 108"', 'viewBox="18 18 72 72" width="512" height="512" style="display:block"')}`,
    path.join(listing, 'icon.png'), { width: 512, height: 512 });
  // GitHub has no API for the social preview; it is uploaded by hand from this file.
  await render(browser, social, path.join(__dirname, '../social-preview.png'), { width: 1280, height: 640 });
  await browser.close();
})();
