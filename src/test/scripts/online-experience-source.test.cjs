const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm'),path=require('node:path')
const root=path.resolve(__dirname,'../../..'),ts=require(path.join(root,'front/node_modules/typescript')),compiled={exports:{}}
vm.runInNewContext(ts.transpileModule(fs.readFileSync(path.join(root,'front/app/resume/online-experience-source.ts'),'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022}}).outputText,{exports:compiled.exports,module:compiled})
const parse=content=>compiled.exports.sourceItems({id:'fixture',revision:7,title:'已有简历',content})
test('plain headings split every entry across all four kinds and preserve descriptions',()=>{
 const body='• 需求分析　保留已确认原文  两个空格。'
 const content=`候选人\n工作经历\n示例甲｜策略部｜AI产品经理\n2026.07 — 至今\n${body}\n实习经历\n示例乙｜产品实习生\n2025-01 — 2025-03\n${body}\n\n示例丙｜产品实习生\n2024-09 — 2024-12\n${body}\n项目经历\n示例工具｜多 Agent 工作台｜个人项目｜2026.11\n${body}\n教育背景\n示例大学｜2024-2025\n建筑设计 硕士研究生\n研究方向：原文。\n\n示例理工大学｜2019-2024\n建筑学（五年制）\n主修课程：原文。\n技能与语言\nSQL`
 const rows=parse(content);assert.equal(rows.length,6)
 assert.equal(rows[0].entry.name,'示例甲');assert.equal(rows[0].entry.role,'AI产品经理')
 assert.equal(rows.filter(r=>r.entry.kind==='INTERNSHIP').length,2)
 assert.equal(rows[3].entry.start,'2026.11');assert.equal(rows[3].entry.end,'2026.11')
 assert.equal(rows[4].entry.degree,'硕士');assert.equal(rows[4].entry.major,'建筑设计');assert.equal(rows[4].entry.start,'2024')
 assert.equal(rows[5].entry.major,'建筑学');assert.equal(rows[5].entry.degree,'')
 assert.equal(rows[0].entry.description,body);assert.ok(rows[4].entry.description.includes('研究方向：原文。'))
 assert.equal(rows[0].source.revision,7);assert.ok(rows[1].source.startLine<rows[2].source.startLine)
 assert.equal(new Set(rows.map(r=>r.source.entryId)).size,rows.length)
})
test('legacy labeled fields and markdown headings remain supported',()=>{
 const rows=parse('## 实习经历\n### 某公司的实习\n公司：示例公司\n职位：产品实习生\n开始年月：2025-01\n结束年月：2025-03\n• 保留职责。\n## 项目经历\n### 示例项目\n• 保留内容。')
 assert.equal(rows.length,2);assert.equal(rows[0].entry.name,'示例公司');assert.equal(rows[0].entry.role,'产品实习生');assert.equal(rows[1].entry.name,'示例项目')
})
test('description edits retain the same source entry identity',()=>{
 const source='工作经历\n示例公司｜产品经理\n2025-01 — 2025-03\n• 原文。'
 assert.equal(parse(source)[0].source.entryId,parse(source.replace('原文','改后'))[0].source.entryId)
})
