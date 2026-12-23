import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const require = createRequire(import.meta.url)
const packageDirectory = path.dirname(path.dirname(require.resolve('@embedpdf/pdfium')))
const output = path.join(root, 'public', 'pdf-editor')
fs.mkdirSync(output, { recursive: true })
for (const [source, target] of [['dist/pdfium.wasm', 'pdfium.wasm'], ['LICENSE', 'LICENSE-embedpdf.txt'], ['LICENSE.pdfium', 'LICENSE-pdfium.txt']]) {
  fs.copyFileSync(path.join(packageDirectory, source), path.join(output, target))
}
if (!fs.existsSync(path.join(output, 'NotoSansSC-Regular.ttf'))) throw new Error('Missing packaged Chinese font: NotoSansSC-Regular.ttf')
console.log('PDF editor engine and licenses staged locally.')
