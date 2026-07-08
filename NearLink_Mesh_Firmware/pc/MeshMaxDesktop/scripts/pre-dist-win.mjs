import { execSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

if (process.platform !== 'win32') process.exit(0)

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..')

for (const exe of ['Mesh MAX Gateway.exe', 'Mesh MAX.exe']) {
  try {
    execSync(`taskkill /IM "${exe}" /F`, { stdio: 'ignore' })
  } catch {
    // not running
  }
}

await new Promise((r) => setTimeout(r, 1500))

const release = path.join(root, 'release')
if (fs.existsSync(release)) {
  for (let i = 0; i < 8; i++) {
    try {
      fs.rmSync(release, { recursive: true, force: true })
      break
    } catch {
      if (i === 7) throw new Error('release/ locked: close Mesh MAX.exe and retry')
      await new Promise((r) => setTimeout(r, 400))
    }
  }
}
