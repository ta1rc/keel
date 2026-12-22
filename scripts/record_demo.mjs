// Records the walkthrough in docs/. Needs Keel running (./run.sh), Google Chrome and ffmpeg.
//   node scripts/record_demo.mjs
import { spawn, execFileSync } from 'node:child_process'
import { mkdtempSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const BASE = process.env.KEEL_URL ?? 'http://localhost:8080'
const CHROME = process.env.CHROME ?? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
const dir = mkdtempSync(join(tmpdir(), 'keel-rec-'))
const sleep = ms => new Promise(r => setTimeout(r, ms))

const chrome = spawn(CHROME, ['--headless=new', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--hide-scrollbars',
  '--remote-debugging-port=9333', `--user-data-dir=${dir}/profile`, '--window-size=1280,800', 'about:blank'], { stdio: 'ignore' })
let page
for (let i = 0; i < 60 && !page; i++) {
  await sleep(500)
  page = await fetch('http://127.0.0.1:9333/json').then(r => r.json()).then(t => t.find(x => x.type === 'page')).catch(() => undefined)
}
const ws = new WebSocket(page.webSocketDebuggerUrl)
await new Promise(r => ws.addEventListener('open', r))
let next = 0
const waiting = new Map()
const frames = []
const send = (method, params = {}) => new Promise(resolve => {
  waiting.set(++next, resolve)
  ws.send(JSON.stringify({ id: next, method, params }))
})
ws.addEventListener('message', e => {
  const m = JSON.parse(e.data)
  if (m.id) waiting.get(m.id)?.(m.result)
  if (m.method === 'Page.screencastFrame') {
    const file = join(dir, `f${String(frames.length).padStart(5, '0')}.jpg`)
    writeFileSync(file, Buffer.from(m.params.data, 'base64'))
    frames.push({ file, at: m.params.metadata.timestamp })
    send('Page.screencastFrameAck', { sessionId: m.params.sessionId })
  }
})
const run = async js => {
  const out = await send('Runtime.evaluate', { expression: js, awaitPromise: true, returnByValue: true })
  if (out.exceptionDetails) throw new Error(out.exceptionDetails.exception?.description ?? js)
  return out.result.value
}
const caption = text => run(`(() => {
  let c = document.getElementById('caption')
  if (!c) { c = document.createElement('div'); c.id = 'caption'; document.body.appendChild(c)
    c.style.cssText = 'position:fixed;left:50%;bottom:22px;transform:translateX(-50%);z-index:99;background:#141419;color:#fff;padding:12px 22px;border-radius:99px;font:600 16px Manrope Variable,system-ui;white-space:nowrap;box-shadow:0 10px 30px rgb(0 0 0/.3);pointer-events:none' }
  c.textContent = ${JSON.stringify(text)}
})()`)
const click = (selector, index = 0) => run(`document.querySelectorAll(${JSON.stringify(selector)})[${index}].click()`)
const nav = label => run(`[...document.querySelectorAll('nav button, nav a')].find(b => b.textContent.startsWith(${JSON.stringify(label)})).click()`)
const scroll = y => run(`window.scrollTo({ top: ${y}, behavior: 'smooth' })`)

await send('Page.enable')
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false })
await send('Page.navigate', { url: BASE })
await sleep(2500)
await send('Page.startScreencast', { format: 'jpeg', quality: 88, everyNthFrame: 1 })

await caption('1. Keel is a demo bank. Choose who to sign in as.'); await sleep(3500)
await click('.person', 0); await sleep(600)
await caption('2. Every payment, live. The books are re-checked every few seconds.'); await sleep(3500)
await scroll(400); await caption('3. Money moving in 3D. Held payments are red and stop half way.'); await sleep(6500)
await scroll(1100); await sleep(1500); await caption('4. Open any payment to see its history, ledger entries and risk.')
await click('tr.open'); await sleep(4500); await click('.close'); await scroll(0)

await nav('Under the hood'); await sleep(800)
await caption('5. Send a suspicious payment and follow it through the backend.')
await click('.segments button', 1); await sleep(1200); await click('.title .primary'); await sleep(3000); await scroll(200); await sleep(6500)
await scroll(0); await caption('6. The same request twice: the money moves only once.')
await click('.segments button', 2); await sleep(1200); await click('.title .primary'); await sleep(5000)

await nav('Stress lab'); await sleep(800)
await caption('7. A mule ring: victims send savings to brand-new accounts.')
await scroll(260); await sleep(1500)
const attack = title => run(`(() => { const s = [...document.querySelectorAll('.scenario')].find(x => x.textContent.includes(${JSON.stringify(title)})); s.querySelector('button').click(); s.scrollIntoView({ block: 'center', behavior: 'smooth' }) })()`)
await attack('Mule ring'); await sleep(4000)
await caption('8. 40 payments race for money that covers 10. Exactly 10 succeed.'); await attack('Double spend'); await sleep(4500)
await caption('9. Try to rewrite the ledger. The database refuses.'); await attack('Rewrite history'); await sleep(4000)
await scroll(0)

await nav('Review'); await sleep(1000)
await caption('10. Each held payment says why, and a person decides.'); await sleep(4000)
await click('.actions .danger'); await sleep(3000)
await caption('11. Light or dark.'); await nav('Overview'); await sleep(1200); await click('.theme'); await sleep(3500); await click('.theme'); await sleep(800)
await click('.me summary'); await sleep(600); await click('.me button'); await sleep(900)
await caption('12. A customer sees only their own accounts.'); await click('.person', 2); await sleep(2000)
await click('.send .primary'); await sleep(3500)

await send('Page.stopScreencast')
ws.close(); chrome.kill()
const list = frames.map((f, i) => `file '${f.file}'\nduration ${((frames[i + 1]?.at ?? f.at + 1) - f.at).toFixed(3)}`).join('\n')
writeFileSync(join(dir, 'frames.txt'), list + `\nfile '${frames.at(-1).file}'\n`)
const ffmpeg = args => execFileSync('ffmpeg', ['-y', '-loglevel', 'error', ...args])
ffmpeg(['-f', 'concat', '-safe', '0', '-i', join(dir, 'frames.txt'), '-vf', 'fps=30,scale=1280:-2', '-c:v', 'libx264', '-crf', '24', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', 'docs/demo.mp4'])
ffmpeg(['-i', 'docs/demo.mp4', '-vf', 'fps=6,scale=800:-2:flags=lanczos,split[a][b];[a]palettegen=max_colors=96:stats_mode=diff[p];[b][p]paletteuse=dither=none:diff_mode=rectangle', 'docs/demo.gif'])
await sleep(500)
rmSync(dir, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 })
console.log(`${frames.length} frames`)
