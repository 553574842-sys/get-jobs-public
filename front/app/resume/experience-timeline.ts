export type TimelineSource = { label: string; text: string; generated?: boolean; arranged?: boolean }

export type TimelineEntry = {
  source: number
  from: number
  to: number
  start: string
  end: string
}

const arrangedHeading = '工作与实习经历'
export const timelineVersionSuffix = ' · 经历排序版'
const workSection = /^(?:工作(?:经历|经验)|实习(?:经历|经验)|任职经历|职业经历|工作[与及和／/、]实习(?:经历)?|professional experience|(?:relevant |work )?experience|employment(?: history)?|internships?(?: experience)?|work history)$/i
const referenceSection = /^(?:独立模拟练习|公开案例参考|公开项目参考)$/
const projectSection = /^(?:项目(?:经历|经验)|个人项目|projects|personal projects)$/i
const otherSection = /^(?:教育(?:背景|经历|与研究)|技能(?:清单|与语言)?|专业技能|个人(?:简介|优势)|自我评价|校园经历|志愿经历|荣誉(?:奖项)?|证书|求职意向|summary|profile|education|skills|awards|certifications|languages|volunteering)$/i
const referenceTitle = /[｜|]\s*(?:独立模拟(?:项目|练习)|公开(?:项目|案例)参考|日常业务参考)$/
const year = String.raw`(?:19|20)\d{2}`
const month = String.raw`(?:1[0-2]|0?[1-9])(?!\d)`
const day = String.raw`(?:3[01]|[12]\d|0?[1-9])(?!\d)`
const monthNames = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec']
const EnglishMonth = String.raw`(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\.?`
const dateToken = String.raw`(?:${year}\s*[年./-]\s*${month}(?:\s*月(?:\s*${day}\s*日)?|[./-]${day})?|${month}[./-]${year}|${EnglishMonth}\s+${year}|${year}年?)`
const dateRange = new RegExp(String.raw`(?<![\d./])(?<start>${dateToken})(?:\s*(?:[-–—~～－]+|[至到]|\bto\b)\s*(?<end>${dateToken}|至今|现在|目前|present|current)|\s*(?:至今|起))(?![\d./])`, 'i')
const singleDate = new RegExp(String.raw`(?<![\d./])(?<side>起始 |截至 )?(?<start>${dateToken})(?![\d./])`, 'i')
const monthValue = /^(?:19|20)\d{2}-(?:0[1-9]|1[0-2])$/
const chosenPeriod = /^所选时间段 (\d{4}-\d{2}|未设起始) — (\d{4}-\d{2}|未设结束)$/
const dateLabel = /^(?:(?:任职|工作|实习)?(?:时间|日期|期间)|(?:employment )?(?:dates?|period))\s*[：:]\s*/i
const lineBreak = /\r\n|\r|\n/
type SectionKind = 'work' | 'reference' | 'project' | ''

function describeHeading(raw: string) {
  const value = raw.trim()
  const markdown = value.match(/^(#{1,6})\s+(.+)$/)
  const name = (markdown?.[2] ?? value).replace(/^\*\*(.+)\*\*$/, '$1').replace(/[:：]\s*$/, '').trim()
  const section: SectionKind = workSection.test(name) ? 'work' : referenceSection.test(name) ? 'reference' : projectSection.test(name) ? 'project' : ''
  return { value, name, markdown, section, boundary: Boolean(section || otherSection.test(name) || (markdown && markdown[1].length < 3)) }
}

export function entryText(sources: TimelineSource[], entry: TimelineEntry) {
  return sources[entry.source].text.slice(entry.from, entry.to)
}

export function entryTitle(text: string) {
  return (text.split(/\r\n|\n|\r/).find(line => line.trim()) ?? '').trim().replace(/^#{1,6}\s+/, '').replace(/\*\*|__/g, '').trim()
}

export function entryId(entry: TimelineEntry) {
  return `${entry.source}:${entry.from}:${entry.to}`
}

export function isGenerated(source: TimelineSource, text: string) {
  return Boolean(source.generated || referenceTitle.test(entryTitle(text)) || (source.arranged && /(?:^|[\r\n])生成参考(?=[\r\n]|$)/.test(text)))
}

function asMonth(value = '') {
  const yearFirst = value.match(/^(\d{4})\s*[年./-]\s*(\d{1,2})(?:\s*月(?:\s*\d{1,2}\s*日)?|[./-]\d{1,2})?$/)
  if (yearFirst) return `${yearFirst[1]}-${yearFirst[2].padStart(2, '0')}`
  const monthFirst = value.match(/^(\d{1,2})[./-](\d{4})$/)
  if (monthFirst) return `${monthFirst[2]}-${monthFirst[1].padStart(2, '0')}`
  const english = value.match(/^([a-z]{3})[a-z]*\.?\s+(\d{4})$/i)
  return english ? `${english[2]}-${String(monthNames.indexOf(english[1].toLowerCase()) + 1).padStart(2, '0')}` : ''
}

function resumePeriod(line: string, standalone = false) {
  const range = dateRange.exec(line)
  const before = (index: number) => line.slice(0, index).trim().replace(/^(?:\*\*|__|[（(\[])+|(?:\*\*|__|[（(\[])+$/g, '').trim()
  const after = (index: number) => line.slice(index).trim().replace(/^(?:\*\*|__|[）)\]])+/, '').trim()
  const isField = (match: RegExpExecArray) => !before(match.index).replace(dateLabel, '').trim() && !after(match.index + match[0].length)
  const single = singleDate.exec(line)
  const match = standalone
    ? (range && isField(range) ? range : single && isField(single) ? single : null)
    : range ?? (single && (single.groups?.side || /[|｜]\s*[*（(\[]*\s*$/.test(line.slice(0, single.index))) && !after(single.index + single[0].length) ? single : null)
  if (!match) return null
  const dates = match.groups ?? {}
  const start = asMonth(dates.start), end = asMonth(dates.end)
  return { from: match.index, to: match.index + match[0].length, start: dates.side === '截至 ' ? '' : start, end: dates.side === '截至 ' ? start : end }
}

function entryDateFields(body: string, arranged: boolean) {
  const fields = []
  for (const line of body.matchAll(/(\r\n|\r|\n)([^\r\n]*)/g)) {
    const value = line[2]
    if (!value.trim() || (arranged && value === '生成参考')) continue
    const legacy = arranged && chosenPeriod.exec(value)
    const period = legacy
      ? { from: 0, to: value.length, start: monthValue.test(legacy[1]) ? legacy[1] : '', end: monthValue.test(legacy[2]) ? legacy[2] : '' }
      : resumePeriod(value, true)
    if (!period) break
    fields.push({ ...period, legacy: Boolean(legacy), line: line.index, offset: line.index + line[1].length, endOfLine: line.index + line[0].length })
  }
  return fields
}

function makeEntry(text: string, source: number, from: number, to: number, arranged = false): TimelineEntry {
  const raw = text.slice(from, to)
  const title = /[^\r\n]*\S[^\r\n]*/.exec(raw)
  const fields = title ? entryDateFields(raw.slice(title.index + title[0].length), arranged) : []
  const picked = fields.find(field => field.legacy) ?? resumePeriod(title?.[0] ?? '') ?? fields[0]
  const { start = '', end = '' } = picked ?? {}
  return { source, from, to, start: end && end < start ? '' : start, end: end && end < start ? '' : end }
}

export function detectExperiences(text: string, source: number, arranged = false): TimelineEntry[] {
  const entries: TimelineEntry[] = []
  let section: SectionKind = ''
  let start = -1
  let end = -1
  let hasBody = false
  let inArrangement = false
  const finish = () => {
    if (start >= 0) entries.push(makeEntry(text, source, start, end, inArrangement))
    start = -1
    hasBody = false
  }
  for (const match of text.matchAll(/[^\r\n]+/g)) {
    const raw = match[0]
    const { value, name, markdown, section: next, boundary } = describeHeading(raw)
    if (!value) continue
    if (boundary) {
      finish()
      section = next
      inArrangement = arranged && name === arrangedHeading
      continue
    }
    if (!section) continue
    const bullet = /^[-*•·]\s+|^\d+[.)、]\s*/.test(value)
    const separateDate = Boolean(resumePeriod(value, true))
    const beginsEntry = inArrangement ? Boolean(markdown) : Boolean(markdown || (!bullet && (/^\*\*[^*]+\*\*/.test(value) || separateDate || dateRange.test(value))))
    if (section === 'project' && beginsEntry) {
      finish()
      if (referenceTitle.test(name)) start = match.index
    } else if (section !== 'project' && (start < 0 || (beginsEntry && (!separateDate || hasBody)))) {
      finish()
      start = match.index
    } else if (start >= 0 && !separateDate) hasBody = true
    if (start >= 0) end = match.index + raw.length
  }
  finish()
  return entries
}

export function selectedExperience(text: string, source: number, start: number, end: number) {
  if (end <= start) return null
  // Textarea offsets count CRLF as a single newline. Convert back before slicing the source.
  let from = start
  let to = end
  let skipped = 0
  for (const match of text.matchAll(/\r\n/g)) {
    const normalizedIndex = match.index - skipped++
    if (normalizedIndex < start) from++
    if (normalizedIndex < end) to++
  }
  return text.slice(from, to).trim() ? makeEntry(text, source, from, to) : null
}

export function timelineKey(sources: TimelineSource[], scope: string) {
  const signatures = sources.map(({ text }) => {
    let hash = 2166136261
    for (let i = 0; i < text.length; i++) hash = Math.imul(hash ^ text.charCodeAt(i), 16777619)
    return `${text.length}-${(hash >>> 0).toString(36)}`
  })
  return `getjobs.resume.timeline.v1:${scope}:${signatures.join(':')}`
}

export function readTimeline(key: string, sources: TimelineSource[]): TimelineEntry[] {
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
    if (Array.isArray(saved) && saved.every(item => item && Number.isInteger(item.source)
      && sources[item.source] && Number.isInteger(item.from) && Number.isInteger(item.to)
      && item.from >= 0 && item.to > item.from && item.to <= sources[item.source].text.length
      && (item.start === '' || monthValue.test(item.start)) && (item.end === '' || monthValue.test(item.end)))) return saved
  } catch { /* Use the automatically detected entries if local state is unavailable. */ }
  return sources.flatMap((source, index) => detectExperiences(source.text, index, source.arranged))
}

export function invalidPeriod(entry: TimelineEntry) {
  return [entry.start, entry.end].some(value => value && !monthValue.test(value)) || Boolean(entry.start && entry.end && entry.end < entry.start)
}

export function composeTimeline(sources: TimelineSource[], entries: TimelineEntry[]) {
  if (!entries.length || !sources.length || entries.some(invalidPeriod)) throw new Error('请先核对时间轴条目和起止年月。')
  const base = sources[0].text
  const newline = base.match(lineBreak)?.[0] ?? '\n'
  const ordered = entries.map(entry => {
    const source = sources[entry.source]
    if (!source || entry.from < 0 || entry.to <= entry.from || entry.to > source.text.length) throw new Error('请重新选择经历的原文范围。')
    const raw = entryText(sources, entry)
    const first = raw.match(/[^\r\n]*\S[^\r\n]*/)
    if (!first || first.index === undefined) throw new Error('请重新选择经历的原文范围。')
    const titleEnd = first.index + first[0].length
    let title = first[0]
    let body = raw.slice(titleEnd)
    const header = resumePeriod(title)
    const fields = entryDateFields(body, Boolean(source.arranged))
    const period = entry.start && entry.end ? `${entry.start} — ${entry.end}` : entry.start ? `起始 ${entry.start}` : entry.end ? `截至 ${entry.end}` : ''
    if (header) title = title.slice(0, header.from) + period + title.slice(header.to)
    const keptField = period && !header ? fields.find(field => !field.legacy) ?? fields[0] : undefined
    for (const field of fields.toReversed()) {
      body = field === keptField
        ? body.slice(0, field.offset + field.from) + period + body.slice(field.offset + field.to)
        : body.slice(0, field.line) + body.slice(field.endOfLine)
    }
    const head = raw.slice(0, first.index) + (/^\s*#{3,6}\s+/.test(title) ? title : `### ${title}`)
    const insertedPeriod = period && !header && !keptField ? newline + period : ''
    const label = source.generated && !referenceTitle.test(entryTitle(raw)) ? `${newline}生成参考` : ''
    return head + insertedPeriod + label + body
  })

  const cuts = entries.filter(entry => entry.source === 0).map(({ from, to }) => ({ from, to })).sort((a, b) => a.from - b.from)
  if (cuts.some((cut, i) => i > 0 && cuts[i - 1].to > cut.from)) throw new Error('时间轴里有重叠条目，请调整原文范围。')
  const headings = Array.from(base.matchAll(/[^\r\n]+/g), match => ({ from: match.index, to: match.index + match[0].length, ...describeHeading(match[0]) }))
    .filter(heading => heading.boundary)
  const affected = cuts[0] && headings.findLast(heading => heading.from < cuts[0].from)
  const anchor = affected && affected.markdown?.[1].length !== 1 ? affected.from : cuts[0]?.from ?? base.length
  // Drop a work or reference heading from the new copy only if every entry beneath it moved.
  for (let i = 0; i < headings.length; i++) {
    const heading = headings[i]
    if (heading.section !== 'work' && heading.section !== 'reference') continue
    const end = headings[i + 1]?.from ?? base.length
    const within = cuts.filter(cut => cut.from >= heading.to && cut.to <= end)
    if (!within.length) continue
    let cursor = heading.to
    const gaps = within.map(cut => {
      const gap = base.slice(cursor, cut.from)
      cursor = cut.to
      return gap
    })
    if ([...gaps, base.slice(cursor, end)].every(gap => !gap.trim())) cuts.push({ from: heading.from, to: end })
  }
  cuts.sort((a, b) => a.from - b.from)
  const section = `${arrangedHeading}${newline}${newline}${ordered.join(newline + newline)}${newline}${newline}`
  let content = ''
  let cursor = 0
  let inserted = false
  for (const cut of cuts) {
    if (!inserted && anchor <= cut.from) {
      content += base.slice(cursor, anchor) + section
      cursor = anchor
      inserted = true
    }
    if (cut.to <= cursor) continue
    content += base.slice(cursor, cut.from)
    cursor = cut.to
  }
  return content + base.slice(cursor) + (inserted ? '' : newline + newline + section)
}

export function carryTimeline(previous: TimelineSource[], scope: string, next: TimelineSource[], nextScope: string) {
  if (!previous.length || previous.length !== next.length) return
  const fromKey = timelineKey(previous, scope)
  const toKey = timelineKey(next, nextScope)
  if (fromKey === toKey) return
  try {
    if (localStorage.getItem(fromKey) === null || localStorage.getItem(toKey) !== null) return
    if (previous.every((source, index) => source.text === next[index].text)) {
      localStorage.setItem(toKey, JSON.stringify(readTimeline(fromKey, previous)))
      return
    }
    if (previous.length !== 1) return
    // Research composition inserts a single block and preserves the surrounding source.
    const before = previous[0].text
    const after = next[0].text
    const added = after.length - before.length
    if (added <= 0) return
    let insertion = 0
    while (insertion < before.length && before[insertion] === after[insertion]) insertion++
    if (before.slice(insertion) !== after.slice(insertion + added)) return
    const entries = readTimeline(fromKey, previous).flatMap(entry => {
      if (entry.to <= insertion) return [entry]
      if (entry.from >= insertion) return [{ ...entry, from: entry.from + added, to: entry.to + added }]
      return []
    })
    const inserted = detectExperiences(after, 0, next[0].arranged).filter(entry => entry.from < insertion + added && entry.to > insertion
      && !entries.some(old => old.from < entry.to && old.to > entry.from))
    localStorage.setItem(toKey, JSON.stringify([...entries, ...inserted]))
  } catch { /* A storage failure must not interrupt saving or composing a resume. */ }
}
