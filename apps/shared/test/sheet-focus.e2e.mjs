// Regression test for keyboard focus in modal sheets. Uses the real shared app,
// with the browser's own Tab navigation and no server or media required.
// Run from apps/shared: node --test test/sheet-focus.e2e.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { build } from 'esbuild';
import { chromium } from 'playwright-core';
import { existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const src = join(dirname(fileURLToPath(import.meta.url)), '..', 'src');
const browserPath = [process.env.BROWSER,
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/microsoft-edge',
].find(p => p && existsSync(p));

const bundle = await build({
  stdin: { contents: "export { sheet, closeTopLayer, installKeys } from './app.ts';",
    resolveDir: src, loader: 'ts' },
  bundle: true, format: 'iife', globalName: 'kinoraTest',
  platform: 'browser', write: false, logLevel: 'silent',
});

async function withPage(run) {
  if (!browserPath) throw new Error('Set BROWSER to a Chromium-based browser');
  const browser = await chromium.launch({ executablePath: browserPath, headless: true,
    args: ['--disable-background-networking'] });
  try {
    const page = await browser.newPage();
    // Route all requests locally: the test does not contact a Kinora server.
    await page.route('**/*', route => route.fulfill({
      contentType: 'text/html',
      body: '<div id="app"><button id="opener">Open</button><button id="outside">Outside</button></div>',
    }));
    await page.goto('http://kinora.test/');
    await page.addScriptTag({ content: bundle.outputFiles[0].text });
    await page.evaluate(() => {
      kinoraTest.installKeys();
      document.getElementById('opener').focus();
    });
    await run(page);
  } finally { await browser.close(); }
}

async function open(page, ids) {
  await page.evaluate(async ids => {
    const body = document.createElement('div');
    for (const id of ids) {
      const button = document.createElement('button');
      button.id = id;
      button.textContent = id;
      body.append(button);
    }
    kinoraTest.sheet('Test sheet', body);
    // Wait for the initial focus timer queued by sheet(), not an arbitrary delay.
    await new Promise(resolve => setTimeout(resolve, 0));
  }, ids);
}

const active = page => page.evaluate(() => document.activeElement.id);
const inTop = page => page.evaluate(() =>
  [...document.querySelectorAll('.layer')].at(-1).contains(document.activeElement));

test('Tab and Shift+Tab wrap within the open sheet', () => withPage(async page => {
  await open(page, ['first', 'last']);
  assert.equal(await active(page), 'first');
  await page.keyboard.press('Tab');
  assert.equal(await active(page), 'last');
  await page.keyboard.press('Tab');
  assert.equal(await active(page), 'first');
  await page.keyboard.press('Shift+Tab');
  assert.equal(await active(page), 'last');
  await page.keyboard.press('Escape');
  assert.equal(await active(page), 'opener');
  await page.keyboard.press('Tab');
  assert.equal(await active(page), 'outside');
}));

test('a sheet with no controls receives focus and does not leak Tab', () => withPage(async page => {
  await open(page, []);
  assert.equal(await inTop(page), true);
  assert.equal(await page.evaluate(() => document.activeElement.getAttribute('role')), 'dialog');
  await page.keyboard.press('Tab');
  assert.equal(await inTop(page), true);
  await page.keyboard.press('Shift+Tab');
  assert.equal(await inTop(page), true);
}));

test('only the top sheet wraps focus and closing it restores the lower sheet', () => withPage(async page => {
  await open(page, ['lower']);
  await open(page, ['upper-first', 'upper-last']);
  assert.equal(await active(page), 'upper-first');
  await page.keyboard.press('Shift+Tab');
  assert.equal(await active(page), 'upper-last');
  await page.keyboard.press('Escape');
  assert.equal(await active(page), 'lower');
  await page.keyboard.press('Tab');
  assert.equal(await active(page), 'lower');
  await page.keyboard.press('Escape');
  assert.equal(await active(page), 'opener');
}));
