import { chromium } from '@playwright/test';
import { createServer } from 'node:http';
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { basename, extname, join, resolve } from 'node:path';
import process from 'node:process';
import { gzipSync } from 'node:zlib';

const [directory, output] = process.argv.slice(2);
if (!directory || !output) throw new Error('Usage: node tests/measure-load.mjs DIST REPORT.md');
const dist = resolve(directory);
const assets = join(dist, 'assets');
const scripts = await Promise.all((await readdir(assets)).filter((name) => name.endsWith('.js')).map(async (name) => {
  const file = await readFile(join(assets, name));
  return { name, bytes: file.length, gzip: gzipSync(file).length };
}));
scripts.sort((a, b) => b.bytes - a.bytes);
const sum = (rows, key) => rows.reduce((total, row) => total + row[key], 0);
const median = (samples) => [...samples].sort((a, b) => a - b)[Math.floor(samples.length / 2)];
const server = createServer(async (request, response) => {
  const path = request.url.startsWith('/assets/') ? join(assets, basename(request.url)) : join(dist, 'index.html');
  try {
    const data = await readFile(path);
    const types = { '.html': 'text/html', '.css': 'text/css', '.js': 'text/javascript' };
    response.writeHead(200, { 'Content-Type': types[extname(path)], 'Cache-Control': 'no-store' });
    response.end(data);
  } catch {
    response.writeHead(404).end();
  }
});
await new Promise((ready) => server.listen(0, '127.0.0.1', ready));
const browser = await chromium.launch({ channel: process.env.FLOWFORGE_BROWSER_CHANNEL || 'chrome' });
const url = `http://127.0.0.1:${server.address().port}/login`;
const samples = [];
try {
  for (let run = 0; run < 6; run++) {
    const context = await browser.newContext({ viewport: { width: 1366, height: 768 } });
    try {
      const page = await context.newPage();
      await page.addInitScript(() => {
        globalThis.metrics = { lcp: 0, shifts: [], tasks: [] };
        new globalThis.PerformanceObserver((list) => {
          for (const item of list.getEntries()) globalThis.metrics.lcp = item.startTime;
        }).observe({ type: 'largest-contentful-paint', buffered: true });
        new globalThis.PerformanceObserver((list) => {
          for (const item of list.getEntries()) if (!item.hadRecentInput) globalThis.metrics.shifts.push([item.startTime, item.value]);
        }).observe({ type: 'layout-shift', buffered: true });
        new globalThis.PerformanceObserver((list) => {
          for (const item of list.getEntries()) globalThis.metrics.tasks.push([item.startTime, item.duration]);
        }).observe({ type: 'longtask', buffered: true });
      });
      await page.goto(url, { waitUntil: 'load' });
      await page.getByRole('button', { name: 'Sign in', exact: true }).waitFor();
      await page.waitForFunction(() => {
        const fcp = globalThis.performance.getEntriesByName('first-contentful-paint')[0]?.startTime;
        return fcp !== undefined && globalThis.performance.now() >= fcp + 2000;
      });
      const sample = await page.evaluate(() => {
        const fcp = globalThis.performance.getEntriesByName('first-contentful-paint')[0]?.startTime;
        const windowEnd = fcp + 2000;
        const resources = globalThis.performance.getEntriesByType('resource');
        const { lcp, shifts, tasks } = globalThis.metrics;
        let start = -Infinity, last = -Infinity, current = 0, cls = 0;
        for (const [time, value] of shifts) {
          if (time - start > 5000 || time - last > 1000) { start = time; current = 0; }
          current += value;
          last = time;
          cls = Math.max(cls, current);
        }
        return {
          resources: resources.length, fcp, lcp, cls,
          blocking: tasks.reduce((total, [time, duration]) => {
            const overlap = Math.min(time + duration, windowEnd) - Math.max(time, fcp);
            return total + Math.max(overlap - 50, 0);
          }, 0),
          loadedScripts: resources.map((entry) => new globalThis.URL(entry.name).pathname.split('/').pop()).filter((name) => name.endsWith('.js')),
        };
      });
      if (!sample.fcp || !sample.lcp) throw new Error('Chrome did not report both paint timings.');
      if (run) samples.push(sample);
    } finally {
      await context.close();
    }
  }
  const entry = scripts.filter(({ name }) => samples[0].loadedScripts.includes(name));
  const rows = samples.map((s, index) => `| ${index + 1} | ${s.resources} | ${s.fcp} | ${s.lcp} | ${s.cls} | ${s.blocking.toFixed(1)} |`);
  await writeFile(output, [
    '# Frontend performance measurement', '',
    `Chrome ${browser.version()}, ${process.platform}, Node ${process.version}. Five cold browser contexts after one discarded warm-up. Desktop 1366 × 768, loopback HTTP, no network or CPU throttling, cache disabled by response policy. Unauthenticated login route, no dataset or API calls required. Capture ends approximately two seconds after FCP.`,
    '', `- Initial JavaScript: ${sum(entry, 'bytes')} bytes minified / ${sum(entry, 'gzip')} gzip bytes (offline gzip).`,
    `- Total JavaScript: ${sum(scripts, 'bytes')} bytes minified / ${sum(scripts, 'gzip')} gzip bytes.`,
    `- Largest chunk: ${scripts[0].bytes} bytes (${scripts[0].name}).`,
    `- Median resources, FCP, LCP, CLS and fixed-window blocking: ${['resources', 'fcp', 'lcp', 'cls', 'blocking'].map((key) => median(samples.map((s) => s[key]))).join(' / ')}.`,
    '- Fixed-window blocking is the sum of overlapping long-task time over 50 ms in the two seconds following FCP. Lighthouse TBT uses a different endpoint. Lighthouse score and Lighthouse TBT were not measured by this script.',
    '', '| Sample | Resources | FCP ms | LCP ms | CLS | Fixed-window blocking ms |', '| --- | ---: | ---: | ---: | ---: | ---: |', ...rows, '',
    '| JavaScript asset | Minified bytes | Gzip bytes | Loaded on login |', '| --- | ---: | ---: | --- |',
    ...scripts.map((s) => `| ${s.name} | ${s.bytes} | ${s.gzip} | ${entry.includes(s) ? 'Yes' : 'No'} |`), '',
  ].join('\n'));
} finally {
  await browser.close();
  server.close();
}
