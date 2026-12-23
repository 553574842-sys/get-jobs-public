export type ExperienceKind = 'EDUCATION' | 'WORK' | 'INTERNSHIP' | 'PROJECT'
export type ExperienceEntry = {
  kind: ExperienceKind | ''; name: string; role: string; start: string; end: string
  description: string; achievement: string; industry: string; simulated: boolean
  degree?: string; major?: string; educationType?: string
}
export type ExperienceSource = { id: string; title: string; content: string; revision?: number }
export type SourceItem = { title: string; entry: ExperienceEntry; source?: {
  documentId: string; revision: number | null; entryId: string; startLine: number; endLine: number
  profileId?: string | null; profileRevision?: number | null
} }
const kinds: Record<string, ExperienceKind | ''> = {
  教育经历: 'EDUCATION', 教育背景: 'EDUCATION', 教育与研究: 'EDUCATION', education: 'EDUCATION',
  职业经历:'WORK', 任职经历:'WORK', 'professional experience':'WORK', 'employment history':'WORK',
  工作经历: 'WORK', 工作经验: 'WORK', 'work experience': 'WORK',
  'internship experience':'INTERNSHIP', 'internship':'INTERNSHIP', 实习经历: 'INTERNSHIP', 实习经验: 'INTERNSHIP', internships: 'INTERNSHIP',
  代表项目:'PROJECT',精选项目:'PROJECT','project experience':'PROJECT', 项目经历: 'PROJECT', 个人项目: 'PROJECT', 项目经验: 'PROJECT', projects: 'PROJECT', 'personal projects': 'PROJECT',
  '工作与实习经历':'', '工作/实习经历': '', '工作／实习经历': '', experience: '',
}
const heading = /^(#{1,6})[ \t]+(.+)$/
const bullet = /^\s*(?:[-*+·•▪●]\s*|\d{1,2}[.)、]\s+)\S/
const month = '(\\d{4}[-./年]\\d{1,2}月?)'
const period = new RegExp(month + '\\s*(?:至|[-–—~～])\\s*(\\d{4}[-./年]\\d{1,2}月?|至今|present|now)', 'i')
const years = /\b(\d{4})\s*[-–—~～至]\s*(\d{4}|至今)\b/
const singleMonth = /^\d{4}[-./年]\d{1,2}月?$/
const otherSection = /^(个人简介|个人优势|技能与语言|专业技能|荣誉奖项|证书|求职意向|工作技能|校园经历|校园活动|课外活动|summary|profile|skills|languages|certifications|核验底稿)[:：]?$/i
const simulation = /独立模拟|模拟(?:项目|练习|任职|实习|经历|测算|数据|工作)|合成测试|虚构|示例数据|\b(?:simulated|fictional)\b/i
const labels: Record<string, keyof ExperienceEntry> = {
  公司: 'name', 公司名称: 'name', 项目名称: 'name', 学校: 'name', 学校名称: 'name',
  职位: 'role', 职位名称: 'role', 岗位: 'role', 项目角色: 'role',
  开始年月: 'start', 开始时间: 'start', 入职时间: 'start', 入学时间: 'start',
  结束年月: 'end', 结束时间: 'end', 离职时间: 'end', 毕业时间: 'end', 所属行业: 'industry',
  学历: 'degree', 学位: 'degree', 专业: 'major', 就读形式: 'educationType',
}
export const kindLabels: Record<ExperienceKind, string> = { EDUCATION: '教育', WORK: '工作', INTERNSHIP: '实习', PROJECT: '项目' }
export function emptyEntry(): ExperienceEntry {
  return { kind: '', name: '', role: '', start: '', end: '', description: '', achievement: '', industry: '', simulated: false, degree: '', major: '', educationType: '' }
}
function plain(line: string) { return line.trim().replace(heading, '$2').replace(/\*\*/g, '').trim() }
function dates(text: string, kind: ExperienceEntry['kind']) {
  const range = text.match(period) || (kind === 'EDUCATION' ? text.match(years) : null)
  if (range) return { start: range[1].replace('/','-'), end: /^(present|now)$/i.test(range[2])?'至今':range[2].replace('/','-'), rest: text.replace(range[0], '').replace(/^[\s|｜]+|[\s|｜]+$/g, '') }
  const parts = text.split(/[|｜]/).map(part => part.trim()), last = parts.at(-1) || ''
  if (kind === 'PROJECT' && singleMonth.test(last)) return { start: last.replace('/','-'), end: last.replace('/','-'), rest: parts.slice(0, -1).join('｜') }
  return null
}
function fingerprint(text: string) { let value = 2166136261; for (const char of text) value = Math.imul(value ^ char.charCodeAt(0), 16777619); return (value >>> 0).toString(16) }

// Extract fields and original line ranges without rewriting the source document.
export function sourceItems(source: ExperienceSource): SourceItem[] {
  const lines = source.content.replace(/\r\n?/g, '\n').split('\n')
  const sample = simulation.test(source.title) || simulation.test(lines.find(line => line.trim()) ?? '')
  const items: SourceItem[] = []
  let section: { kind: ExperienceEntry['kind']; depth: number } | undefined
  let current: { title: string; entry: ExperienceEntry; body: string[]; start: number; last: number } | undefined
  function finish() {
    if (!current) return
    const { entry, body } = current
    entry.description = body.join('\n').replace(/^(?:[ \t]*\n)+|(?:\n[ \t]*)+$/g, '')
    if (!entry.name && !entry.description) { current = undefined; return }
    entry.simulated = sample || simulation.test(current.title + '\n' + entry.description)
    items.push({ title: current.title, entry, source: { documentId: source.id, revision: source.revision ?? null,
      entryId: fingerprint(entry.kind + '|' + entry.name + '|' + entry.role + '|' + entry.start + '|' + entry.end), startLine: current.start + 1, endLine: current.last + 1 } })
    current = undefined
  }
  function begin(title: string, index: number) {
    finish()
    const entry = { ...emptyEntry(), kind: section!.kind }, parsed = dates(title, section!.kind)
    if (parsed) { entry.start = parsed.start; entry.end = parsed.end }
    const parts = (parsed?.rest ?? title).split(/[|｜]/).map(part => part.trim()).filter(Boolean)
    if((!entry.kind||entry.kind==='WORK')&&/实习生|实习岗|实习$|实习[｜| ]|\bintern(ship)?\b/i.test(title))entry.kind='INTERNSHIP'
    if(!entry.kind&&parts.length>1&&/^(全职|正式员工|正式工作)$/.test(parts[1]))entry.kind='WORK'
    if(entry.kind==='EDUCATION'&&parts.length===1){
      const school=parts[0].match(/^(.+?(?:大学|学院|University|College))\s+(.+(?:博士|硕士|本科|学士|大专|专科).*|(?:博士|硕士|本科|学士|大专|专科).+)$/i)
      if(school)parts.splice(0,1,school[1],school[2])
    }
    if(entry.kind==='EDUCATION'&&parts.length>1){
      const detail=parts.slice(1).join(' ')
      const degree=detail.match(/博士|硕士|本科|学士|大专|专科/)
      if(degree){
        entry.degree=degree[0]==='学士'?'本科':degree[0]==='专科'?'大专':degree[0]
        entry.major=detail.replace(/非全日制|全日制|博士|硕士|本科|学士|大专|专科|研究生|[（()）·]/g,' ').trim()
        entry.educationType=detail.match(/非全日制|全日制/)?.[0]||''
      }
    }
    if (entry.kind === 'PROJECT') {
      const role = parts.find(part => /^(项目负责人|产品负责人|技术负责人|独立开发者|产品经理|AI\s*产品经理)$/.test(part))
      entry.role = role || ''
      entry.name = parts.filter(part => !/^(个人项目|项目经历|独立模拟项目|独立模拟练习)$/.test(part) && part !== role).join('｜')
    } else { entry.name = parts[0] || ''; if (entry.kind !== 'EDUCATION') entry.role = parts.length > 1 ? parts.at(-1)! : '' }
    current = { title, entry, body: [], start: index, last: index }
  }
  for (let index = 0; index < lines.length; index++) {
    const raw = lines[index], text = plain(raw), markdown = raw.trim().match(heading), key = text.replace(/[:：]$/, '').replace(/^([\u4e00-\u9fa5]{4,8})\s+(education|projects?|work experience|internships?|experience)$/i,'$1').toLowerCase()
    const next = lines.slice(index + 1).find(line => line.trim())
    if (text === '核验底稿') { finish(); break }
    if (Object.hasOwn(kinds, key)) { finish(); section = { kind: kinds[key], depth: markdown?.[1].length ?? 2 }; continue }
    if (!section) continue
    if (otherSection.test(text) || markdown && markdown[1].length <= section.depth) { finish(); section = undefined; continue }
    const field = text.match(/^(?:[-*] )?([^：:]{2,8})[:：][ \t]*(\S.*)$/), nextDates = next && dates(plain(next), section.kind)
    const entryHeading = text && !bullet.test(raw) && !field && !/^https?:\/\//.test(text)
      && (Boolean(markdown) || Boolean(dates(text, section.kind)?.rest) || Boolean(nextDates && !nextDates.rest)
        || (!/[：:。？！]/.test(text) && bullet.test(next ?? '') && !dates(text, section.kind)))
    if (entryHeading) { begin(text, index); continue }
    if (!current && text) current = { title: text, entry: { ...emptyEntry(), kind: section.kind }, body: [], start: index, last: index }
    if (!current) continue
    current.last = index
    if (field && Object.hasOwn(labels, field[1])) { Object.assign(current.entry, { [labels[field[1]]]: field[2] }); continue }
    const parsed = dates(text, section.kind)
    if (parsed && !parsed.rest) { current.entry.start = parsed.start; current.entry.end = parsed.end; continue }
    if (section.kind === 'EDUCATION' && !current.entry.major && text && !field && !bullet.test(raw)) {
      const degree = text.match(/博士|硕士|本科|学士|大专|专科/)
      if (degree || /[（(]五年制[）)]/.test(text)) {
        current.entry.degree = degree ? (({ 学士: '本科', 专科: '大专' } as Record<string, string>)[degree[0]] || degree[0]) : ''
        current.entry.major = text.replace(/博士|硕士|本科|学士|大专|专科|研究生|非全日制|全日制|[（(]五年制[）)]/g, '').trim()
        if (/非全日制|全日制/.test(text)) current.entry.educationType = text.includes('非全日制') ? '非全日制' : '全日制'
      }
    }
    current.body.push(raw)
  }
  finish()
  return items
}
