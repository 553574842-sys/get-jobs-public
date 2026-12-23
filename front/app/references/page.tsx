'use client'

import { useEffect, useRef } from 'react'
import { ChevronDown, Search, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { mountReferencePanel } from './reference-panel'
import './references.css'

const years = Array.from({ length: 37 }, (_, index) => 2026 - index)
const months = Array.from({ length: 12 }, (_, index) => index + 1)
const dates = [
  { name: 'start', label: '就读起始年', options: years },
  { name: 'start_month', label: '就读起始月', options: months },
  { name: 'end', label: '就读结束年', options: years },
  { name: 'end_month', label: '就读结束月', options: months },
]
const countries = [
  "英国", "美国", "加拿大", "澳大利亚", "新西兰", "爱尔兰", "德国",
  "法国", "荷兰", "比利时", "瑞士", "奥地利", "意大利", "西班牙",
  "葡萄牙", "丹麦", "瑞典", "挪威", "芬兰", "波兰", "捷克",
  "日本", "韩国", "新加坡", "马来西亚", "中国香港", "中国澳门", "中国台湾",
  "中国内地", "印度", "阿联酋", "以色列", "南非", "巴西", "墨西哥",
]
const quickRoles = ['AI 产品经理', '数据分析师', '传媒内容运营']
const companySizes = [
  { value: 'any', label: '不限规模' },
  { value: 'large', label: '大厂 · 5,000 人及以上' },
  { value: 'medium', label: '中厂 · 250–4,999 人' },
  { value: 'small', label: '小厂 · 1–249 人' },
  { value: 'unknown', label: '规模待核实' },
]

export default function ReferencesPage() {
  const root = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (root.current) return mountReferencePanel(root.current)
  }, [])

  return <div ref={root} className="reference-page">
    <header className="web-page-heading flow-heading">
      <div>
        <h1>实习经历参考</h1>
        <p>按岗位筛选企业，最多选 10 家。每家生成一份工作参考，量化数据为示例。</p>
      </div>
    </header>

    <div className="reference-layout">
      <form id="query" className="web-panel">
        <h2>1. 填写筛选条件</h2>
        <div className="years">
          {dates.map(({ name, label, options }) => (
            <label className="web-field" key={name}>
              <span>{label} <span className="required-mark" aria-hidden="true">*</span></span>
              <select name={name} required>
                <option value="">请选择</option>
                {options.map(value => <option key={value} value={String(value).padStart(2, '0')}>{value}</option>)}
              </select>
            </label>
          ))}
        </div>

        <label className="web-field">
          <span>目标国家／地区 <span className="required-mark" aria-hidden="true">*</span></span>
          <select name="country" required>
            <option value="">请选择国家／地区</option>
            {countries.map(country => <option key={country}>{country}</option>)}
          </select>
        </label>
        <label className="web-field">
          <span>目标城市 <span className="required-mark" aria-hidden="true">*</span></span>
          <select id="city" name="city" required disabled><option value="">请先选择国家／地区</option></select>
        </label>
        <label className="web-field" id="custom-city-label" hidden>
          <span>其他城市 <span className="required-mark" aria-hidden="true">*</span></span>
          <input id="custom-city" maxLength={80} disabled />
        </label>

        <fieldset className="role-picker">
          <legend>目标岗位 <span className="required-mark" aria-hidden="true">*</span></legend>
          <Button id="open-role-picker" type="button" variant="outline" className="role-select-trigger"
            aria-haspopup="dialog" aria-controls="role-dialog" aria-expanded="false">
            <span id="role-selected-name">选择或搜索岗位</span>
            <ChevronDown aria-hidden="true" />
          </Button>
          <p id="role-selected-path" className="hint role-selected-path" hidden />
          <div className="role-picks" id="role-picks">
            {quickRoles.map(role => <Button key={role} type="button" variant="outline" size="sm" data-role={role}>{role}</Button>)}
          </div>
          <label className="web-field" id="custom-role-label" hidden>
            <span>自定义岗位 <span className="required-mark" aria-hidden="true">*</span></span>
            <input id="custom-role" maxLength={120} placeholder="输入自定义岗位名称" />
          </label>
          <input type="hidden" name="role" id="role-value" />
        </fieldset>

        <details className="company-filter">
          <summary>企业筛选（可选）</summary>
          <label className="reference-checkbox">
            <input type="checkbox" name="fortune_only" id="fortune-only" value="true" />仅世界 500 强
          </label>
          <label className="reference-checkbox">
            <input type="checkbox" name="startup_only" id="startup-only" value="true" />仅初创企业
          </label>
          <label className="web-field">
            企业规模
            <select name="company_size">
              {companySizes.map(size => <option key={size.value} value={size.value}>{size.label}</option>)}
            </select>
          </label>
          <label className="web-field">
            企业知名度
            <select name="company_recognition">
              <option value="any">不限知名度</option>
              <option value="public">大众知名</option>
              <option value="industry">行业知名</option>
              <option value="unknown">知名度待核实</option>
            </select>
          </label>
          <label className="web-field">
            行业大类
            <select id="industry" name="industry"><option value="">不限行业</option></select>
          </label>
          <label className="web-field">
            细分行业
            <select id="subindustry" name="subindustry" disabled><option value="">不限细分行业</option></select>
          </label>
          <p id="industry-status" className="hint" role="status" />
        </details>

        <label className="web-field">
          岗位 JD（选填）
          <textarea name="jd" maxLength={12000} placeholder="粘贴岗位描述文字，或按 Ctrl+V 粘贴截图" />
        </label>
        <div id="jd-attachment" hidden>
          <img id="jd-preview" alt="已粘贴的 JD 截图" />
          <Button id="remove-jd-image" type="button" variant="outline" size="sm">移除截图</Button>
          <Button id="retry-jd-image" type="button" variant="outline" size="sm" hidden>重新识别</Button>
        </div>
        <p id="jd-image-status" className="status" role="status" />
        <div id="jd-review" hidden>
          <label className="web-field">
            JD 截图识别结果
            <textarea id="jd-extracted" maxLength={12000} rows={7} />
          </label>
          <Button id="confirm-jd-image" type="button" size="sm">使用识别文字</Button>
        </div>
      </form>

      <div className="results-stack">
        <section className="web-panel" aria-labelledby="results">
          <h2 id="results">2. 选择匹配企业</h2>
          <p id="candidates-meta" className="hint"></p>
          <p id="candidates-status" className="status" role="status">填写岗位、地区和年月后查看企业。</p>
          <div id="candidate-controls" className="selection-bar" hidden>
            <span id="selection-count" className="hint" role="status">已选 0 / 10 家</span>
            <Button id="generate-selected" type="button" disabled>为所选企业生成</Button>
          </div>
          <div id="candidates-list" className="candidate-scroll" role="region" aria-label="匹配企业列表" tabIndex={-1}></div>
        </section>
        <section id="reference-results" className="web-panel" aria-labelledby="reference-heading" hidden>
          <h2 id="reference-heading" tabIndex={-1}>3. 生成结果</h2>
          <div id="reference-progress" className="reference-progress" hidden>
            <p id="reference-progress-message" role="status" aria-atomic="true" />
            <div id="reference-progress-meter" className="reference-progress-meter" role="progressbar" aria-label="企业参考生成进度">
              <span className="reference-progress-fill" />
            </div>
            <div className="reference-progress-meta">
              <span id="reference-progress-count" />
              <span id="reference-progress-clock" />
            </div>
          </div>
          <p id="reference-status" className="status" role="status"></p>
          <div id="generated-references"></div>
        </section>
        <section className="web-panel" aria-labelledby="saved-heading">
          <h2 id="saved-heading">已保存参考</h2>
          <p id="saved-status" className="status" role="status">正在读取…</p>
          <div id="saved-references"></div>
        </section>
      </div>
    </div>

    <dialog id="role-dialog" className="role-dialog" aria-labelledby="role-dialog-title">
      <header className="role-dialog-head">
        <h2 id="role-dialog-title">选择岗位</h2>
        <Button id="close-role-picker" type="button" variant="ghost" size="icon" aria-label="关闭岗位选择">
          <X aria-hidden="true" />
        </Button>
      </header>
      <div className="role-dialog-search">
        <label htmlFor="role-search" className="sr-only">搜索全部岗位</label>
        <Search aria-hidden="true" size={16} />
        <Input id="role-search" type="search" maxLength={80} placeholder="搜索岗位或方向，如 AI 产品经理、会计"
          autoComplete="off" />
      </div>
      <p id="role-catalog-status" className="hint role-dialog-status" role="status">正在读取岗位目录…</p>
      <div id="role-browser" className="role-browser" hidden>
        <nav className="role-family-nav" aria-label="岗位大类">
          <div id="role-families" className="role-families" />
        </nav>
        <section id="role-directions" className="role-directions" aria-label="细分方向和岗位" />
      </div>
      <section id="role-search-view" className="role-search-view" aria-label="岗位搜索结果" hidden>
        <p id="role-search-status" className="hint" role="status" />
        <div id="role-search-results" className="role-search-results" />
        <Button id="role-search-more" type="button" variant="outline" size="sm" hidden>查看更多</Button>
      </section>
      <footer className="role-dialog-footer">
        <Button id="custom-role-choice" type="button" variant="outline" size="sm">自定义岗位</Button>
      </footer>
    </dialog>
  </div>
}
