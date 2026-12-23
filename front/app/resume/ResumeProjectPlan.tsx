'use client'

import HelpTip from '@/components/ui/help-tip'

import { useState } from 'react'
import { Button } from '@/components/ui/button'
import styles from './resume.module.css'

export type ProjectChoice = { line: number; points: { line: number; label: string }[] }
export type ProjectPlan = {
  requirements: { text: string; evidenceLines: number[] }[]
  labels: Record<string, string>
  selection: ProjectChoice[] | null
  educationFirst: boolean
}
export type SourceProject = { line: number; title: string; bullets: number[] }

type DraftProject = {
  line: number; title: string; included: boolean
  points: { line: number; label: string; included: boolean }[]
}

type Props = {
  plan: ProjectPlan; projects: SourceProject[]; source: string
  educationCanMove: boolean; busy: boolean
  onConfirm: (choices: ProjectChoice[], educationFirst: boolean) => void; onBack: () => void
}

const labelPattern = /^\p{Script=Han}{4}$/u
const bulletPrefix = /^\s*(?:[-*+·•▪●]\s*|\d{1,2}[.)、]\s+)/u

function move<T>(items: T[], index: number, direction: -1 | 1) {
  const next = items.slice()
  const target = index + direction
  if (target >= 0 && target < next.length) [next[index], next[target]] = [next[target], next[index]]
  return next
}

export default function ResumeProjectPlan({ plan, projects, source, educationCanMove, busy, onConfirm, onBack }: Props) {
  const lines = source.split(/\r\n|\r|\n/)
  const evidenceOrder = [...new Set(plan.requirements.flatMap(item => item.evidenceLines))]
  const rank = new Map(evidenceOrder.map((line, index) => [line, index]))
  const score = (line: number) => rank.get(line) ?? Number.MAX_SAFE_INTEGER
  function arrange(recommended: boolean, saved: ProjectChoice[] | null = null): DraftProject[] {
    const chosen = new Map(saved?.map(project => [project.line, project.points]))
    const savedOrder = new Map(saved?.map((project, index) => [project.line, index]))
    const projectScore = (project: SourceProject) => Math.min(...project.bullets.map(score))
    const sorted = projects.slice()
    if (saved) sorted.sort((a, b) => (savedOrder.get(a.line) ?? Infinity) - (savedOrder.get(b.line) ?? Infinity))
    else if (recommended) sorted.sort((a, b) => projectScore(a) - projectScore(b))
    return sorted.map(project => {
      const savedPoints = chosen.get(project.line) || []
      const savedLabels = new Map(savedPoints.map(point => [point.line, point.label]))
      const pointLines = saved ? [...savedPoints.map(point => point.line), ...project.bullets.filter(line => !savedLabels.has(line))]
        : recommended ? project.bullets.slice().sort((a, b) => score(a) - score(b)) : project.bullets
      return {
        line: project.line, title: project.title, included: saved === null || chosen.has(project.line),
        points: pointLines.map(line => {
          const rawLabel = lines[line - 1].replace(bulletPrefix, '').split(/[：:]/, 2)
          const existing = rawLabel.length === 2 && rawLabel[1].trim() && labelPattern.test(rawLabel[0]) ? rawLabel[0] : ''
          return { line, label: savedLabels.get(line) ?? (existing || (recommended ? plan.labels[line] || '' : '')),
            included: saved === null || (chosen.has(project.line) ? savedLabels.has(line) : true) }
        }),
      }
    })
  }

  const [draft, setDraft] = useState(() => arrange(true, plan.selection))
  const [educationFirst, setEducationFirst] = useState(plan.educationFirst)
  const choices = draft.filter(project => project.included).map(project => ({
    line: project.line, points: project.points.filter(point => point.included).map(point => ({ line: point.line, label: point.label.trim() })),
  }))
  const invalid = projects.length > 0 && (!choices.length || choices.some(project => project.points.length < 3 || project.points.length > 4
    || new Set(project.points.map(point => point.label)).size !== project.points.length
    || project.points.some(point => !labelPattern.test(point.label))))
  const missingLabels = choices.flatMap(project => project.points).filter(point => !point.label).length

  function changeProject(line: number, update: (project: DraftProject) => DraftProject) {
    setDraft(items => items.map(project => project.line === line ? update(project) : project))
  }

  return <div className={`${styles.workspace} ${styles.planWorkspace}`}>
    <section className={styles.panel} aria-labelledby="project-selection">
      <div className={styles.sectionHeader}><div><h2 id="project-selection">这份简历包含哪些项目？</h2>
        <p>{projects.length ? `已选 ${choices.length} 个项目。你可以调整项目顺序、选用的要点和短标题。` : '当前母版没有可安全拆分的项目。你仍可核对岗位要求并继续逐条改写。'}</p></div></div>
      {projects.length === 0 && <HelpTip label="操作提示"><p>如需排序，可在母版的「项目经历」下让每个项目名称独占一行，并用「•」标记每条要点。</p></HelpTip>}
      {draft.length > 0 && <>
        <div className={styles.planToolbar}>
          <Button size="sm" variant="outline" disabled={busy} onClick={() => setDraft(arrange(true))}>恢复岗位推荐</Button>
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => { setDraft(arrange(false)); setEducationFirst(false) }}>沿用母版</Button>
        </div>
        <ol className={styles.planList}>{draft.map((project, index) => {
          const relevant = plan.requirements.filter(requirement => project.points.some(point => requirement.evidenceLines.includes(point.line)))
          return <li key={project.line}>
            <div className={styles.planRow}>
              <label><input type="checkbox" checked={project.included} disabled={busy} onChange={event => changeProject(project.line, item => ({ ...item, included: event.target.checked }))} />{project.title}</label>
              <div className={styles.planMoves}>
                <Button size="sm" variant="ghost" aria-label={`上移${project.title}`} disabled={busy || index === 0} onClick={() => setDraft(items => move(items, index, -1))}>上移</Button>
                <Button size="sm" variant="ghost" aria-label={`下移${project.title}`} disabled={busy || index === draft.length - 1} onClick={() => setDraft(items => move(items, index, 1))}>下移</Button>
              </div>
            </div>
            {relevant.length > 0 && <p className={styles.hint}>对应要求 · {relevant.map(item => item.text).join('、')}</p>}
            <details className={styles.evidence}><summary>选用 {project.points.filter(point => point.included).length} / {project.points.length} 条要点</summary>
              <ol className={styles.planPoints}>{project.points.map((point, pointIndex) => <li key={point.line}>
                <label className={styles.pointSource}><input type="checkbox" aria-label={`选用第 ${point.line} 行`} checked={point.included} disabled={busy || !project.included}
                  onChange={event => changeProject(project.line, item => ({ ...item, points: item.points.map(value => value.line === point.line ? { ...value, included: event.target.checked } : value) }))} />
                  <span>{lines[point.line - 1]}</span></label>
                <div className={styles.pointControls}>
                  <input type="text" aria-label={`第 ${point.line} 行的短标题`} className={styles.pointLabel} maxLength={4} value={point.label} placeholder="四字能力标签"
                    disabled={busy || !project.included || !point.included} onChange={event => changeProject(project.line, item => ({ ...item, points: item.points.map(value => value.line === point.line ? { ...value, label: event.target.value } : value) }))} />
                  <Button size="sm" variant="ghost" aria-label={`上移第 ${point.line} 行`} disabled={busy || pointIndex === 0 || !project.included}
                    onClick={() => changeProject(project.line, item => ({ ...item, points: move(item.points, pointIndex, -1) }))}>上移</Button>
                  <Button size="sm" variant="ghost" aria-label={`下移第 ${point.line} 行`} disabled={busy || pointIndex === project.points.length - 1 || !project.included}
                    onClick={() => changeProject(project.line, item => ({ ...item, points: move(item.points, pointIndex, 1) }))}>下移</Button>
                </div>
              </li>)}</ol>
            </details>
          </li>
        })}</ol>
      </>}
      {educationCanMove && <label className={styles.educationOption}><input type="checkbox" checked={educationFirst} disabled={busy}
        onChange={event => setEducationFirst(event.target.checked)} />教育经历放到工作和项目经历前</label>}
      {invalid && <p className={styles.hint}>每个项目须保留 3–4 条，每条填写不同的四字标签。要点不足时返回材料补充实际工作。</p>}
      {missingLabels > 0 && <p className={styles.hint}>{missingLabels} 条要点的短标题为空，可在要点详情里补充。</p>}
      <div className={styles.actions}><Button disabled={busy || invalid} onClick={() => onConfirm(choices, educationFirst)}>{busy ? '正在确认…' : '确认内容，继续改写'}</Button>
        <Button variant="ghost" disabled={busy} onClick={onBack}>返回选择岗位</Button></div>
    </section>
    <aside className={styles.panel} aria-labelledby="job-requirements">
      <div className={styles.sectionHeader}><div><h2 id="job-requirements">岗位要求与原文依据</h2><HelpTip label="操作提示"><p>核对推荐是否贴合你的实际职责。</p></HelpTip></div></div>
      {plan.requirements.length === 0 ? <HelpTip label="操作提示"><p>模型没有返回可核对的岗位要求，可继续查看诊断与缺口。</p></HelpTip>
        : <ol className={styles.requirementList}>{plan.requirements.map(item => <li key={item.text}><strong>{item.text}</strong>
          {item.evidenceLines.length > 0 ? <details className={styles.evidence}><summary>查看 {item.evidenceLines.length} 处原文</summary>
            {item.evidenceLines.map(line => <blockquote key={line}>第 {line} 行 · {lines[line - 1]}</blockquote>)}</details>
            : <HelpTip label="操作提示"><p>母版缺少对应证据</p></HelpTip>}
        </li>)}</ol>}
    </aside>
  </div>
}
