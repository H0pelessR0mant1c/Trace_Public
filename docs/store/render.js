const { chromium } = require('playwright');
(async () => {
  const dir = process.argv[2];
  const b = await chromium.launch(); const p = await b.newPage({ viewport: { width: 1080, height: 1920 }, deviceScaleFactor: 1 });
  await p.goto('file://' + dir + '/slides.html'); await p.waitForTimeout(500);
  const names = ['01-hero', '02-private', '03-cleanup', '04-fix', '05-colours', '06-models'];
  for (let i = 0; i < 6; i++) await (await p.$('#s' + (i + 1))).screenshot({ path: dir + '/' + names[i] + '.png' });
  await b.close();
})();
