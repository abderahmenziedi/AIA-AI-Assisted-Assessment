// Captures authenticated AIA screens for the PFE report.
// Usage: node capture.js
const puppeteer = require('puppeteer-core');

const BASE = 'http://localhost:4200';
const EMAIL = 'wael.report-160509@acadelys.io';
const PASSWORD = 'LiveTest!2345';
const OUT = 'd:\\PFE WAEL\\Project\\REPORT\\screenshots';
const JOB_ID = '01M0T4W2BN9JEF7ET5TN7ASKGC';

const SHOTS = [
  { url: `${BASE}/recruiter/analytics`, file: 'sprint10-analytics-dashboard.png', full: true },
  { url: `${BASE}/recruiter/jobs/${JOB_ID}?tab=analytics`, file: 'sprint10-job-analytics.png', full: true },
  { url: `${BASE}/recruiter/jobs`, file: 'chap5-design-system.png', full: false },
];

(async () => {
  const browser = await puppeteer.launch({
    executablePath: 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    headless: 'new',
    args: ['--window-size=1440,960'],
    defaultViewport: { width: 1440, height: 960 },
  });
  const page = await browser.newPage();

  // Login
  await page.goto(`${BASE}/auth/login`, { waitUntil: 'networkidle0', timeout: 30000 });
  await page.type('input[type="email"], input[name="email"], input[formcontrolname="email"]', EMAIL);
  await page.type('input[type="password"]', PASSWORD);
  await Promise.all([
    page.waitForNavigation({ waitUntil: 'networkidle0', timeout: 30000 }),
    page.click('button[type="submit"]'),
  ]);
  console.log('Logged in:', page.url());

  for (const shot of SHOTS) {
    await page.goto(shot.url, { waitUntil: 'networkidle0', timeout: 30000 });
    await new Promise(r => setTimeout(r, 2500)); // let async data + animations settle
    await page.screenshot({ path: `${OUT}\\${shot.file}`, fullPage: shot.full });
    console.log('Saved', shot.file);
  }

  await browser.close();
})().catch(e => { console.error(e); process.exit(1); });
