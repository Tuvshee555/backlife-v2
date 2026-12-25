// Runs the example titles in tools/topics_cases.json through the browser extension's own
// word lists:  node tools/pc/test/topics.js
const fs = require('fs');
const path = require('path');
const { execSync } = require('child_process');
const ext = path.join(__dirname, '..', 'ext');

global.window = {};
global.document = { title: 'x', head: null };
global.sessionStorage = { getItem() { return null; } };
const timer = global.setTimeout;
global.setTimeout = () => 0;
(0, eval)(fs.readFileSync(path.join(ext, 'common.js'), 'utf8'));
global.setTimeout = timer;

const cases = JSON.parse(fs.readFileSync(path.join(__dirname, '..', '..', 'topics_cases.json'), 'utf8'));
let n = 0, wrong = 0;
for (const [want, titles] of Object.entries(cases)) {
  for (const t of titles) {
    n++;
    const got = window.BL.banned(t) || 'fine';
    if (got !== want) { wrong++; console.log(`WRONG: [${t}] -> ${got}, wanted ${want}`); }
  }
}
for (const f of fs.readdirSync(ext)) if (f.endsWith('.js')) execSync(`node --check "${path.join(ext, f)}"`);
console.log(`extension topics: ${n} cases, wrong: ${wrong}`);
process.exit(wrong ? 1 : 0);
