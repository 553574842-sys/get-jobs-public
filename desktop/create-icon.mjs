import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'

const directory = path.dirname(fileURLToPath(import.meta.url))
const root = path.dirname(directory)
const require = createRequire(import.meta.url)
// Reuse the SVG renderer already installed with Next.js.
const sharp = createRequire(require.resolve('next/package.json', { paths: [path.join(root, 'front')] }))('sharp')

function iconSvg() {
  const publicDirectory = path.join(root, 'front', 'public')
  const source = fs.readFileSync(path.join(publicDirectory, 'logo.svg'), 'utf8')
  const viewBox = source.match(/viewBox="([^"]+)"/)[1]
  const geometry = source.match(/<svg\b[^>]*>([\s\S]*?)<\/svg>/)[1]
  const icon = `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512"><rect width="512" height="512" rx="112" fill="#1d1d1f"/><svg x="48" y="48" width="416" height="416" viewBox="${viewBox}" fill="#fff">${geometry}</svg></svg>\n`
  return icon
}

export async function createIcons(destination) {
  const publicDirectory = path.join(root, 'front', 'public')
  const icon = iconSvg()
  const sizes = [16, 24, 32, 48, 64, 128, 256]
  const images = await Promise.all(sizes.map(size => sharp(Buffer.from(icon)).resize(size, size).png().toBuffer()))
  const header = Buffer.alloc(6 + sizes.length * 16)
  header.writeUInt16LE(1, 2)
  header.writeUInt16LE(sizes.length, 4)
  let offset = header.length
  for (let index = 0; index < sizes.length; index++) {
    const entry = 6 + index * 16
    header[entry] = header[entry + 1] = sizes[index] % 256
    header.writeUInt16LE(1, entry + 4)
    header.writeUInt16LE(32, entry + 6)
    header.writeUInt32LE(images[index].length, entry + 8)
    header.writeUInt32LE(offset, entry + 12)
    offset += images[index].length
  }
  const ico = Buffer.concat([header, ...images])
  fs.mkdirSync(destination, { recursive: true })
  fs.writeFileSync(path.join(publicDirectory, 'app-icon.svg'), icon)
  fs.writeFileSync(path.join(root, 'front', 'app', 'favicon.ico'), ico)
  fs.writeFileSync(path.join(destination, 'app-icon.ico'), ico)
  fs.writeFileSync(path.join(destination, 'app-icon.svg'), icon)
  await sharp(Buffer.from(icon)).png().toFile(path.join(destination, 'app-icon.png'))
  console.log(`Opportunity door icons: ${sizes.join(', ')} px`)
}

export async function createMacIcon(destination) {
  const source = Buffer.from(iconSvg())
  const entries = await Promise.all([
    ['icp4', 16], ['icp5', 32], ['icp6', 64], ['ic07', 128],
    ['ic08', 256], ['ic09', 512], ['ic10', 1024],
  ].map(async ([type, size]) => {
    const png = await sharp(source).resize(size, size).png().toBuffer()
    const header = Buffer.alloc(8)
    header.write(type, 0, 'ascii')
    header.writeUInt32BE(png.length + 8, 4)
    return Buffer.concat([header, png])
  }))
  const header = Buffer.alloc(8)
  header.write('icns', 0, 'ascii')
  header.writeUInt32BE(8 + entries.reduce((sum, entry) => sum + entry.length, 0), 4)
  fs.mkdirSync(destination, { recursive: true })
  fs.writeFileSync(path.join(destination, 'app-icon.icns'), Buffer.concat([header, ...entries]))
  await sharp(source).png().toFile(path.join(destination, 'app-icon.png'))
}
