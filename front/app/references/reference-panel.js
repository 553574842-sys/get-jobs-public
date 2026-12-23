import { mountRolePicker } from './role-picker';

import { buttonVariants } from '@/components/ui/button'
import { publicPath } from '@/lib/api'

const cityOptions = {
  "英国": [
    "伦敦",
    "曼彻斯特",
    "爱丁堡",
    "格拉斯哥",
    "伯明翰",
    "布里斯托",
    "剑桥",
    "牛津",
    "利兹",
    "利物浦",
    "谢菲尔德",
    "诺丁汉",
    "南安普敦",
    "卡迪夫",
    "贝尔法斯特",
    "考文垂",
    "巴斯",
    "纽卡斯尔"
  ],
  "美国": [
    "纽约",
    "波士顿",
    "旧金山",
    "圣何塞",
    "西雅图",
    "洛杉矶",
    "圣迭戈",
    "芝加哥",
    "奥斯汀",
    "达拉斯",
    "休斯敦",
    "费城",
    "华盛顿特区",
    "亚特兰大",
    "匹兹堡",
    "丹佛",
    "底特律",
    "迈阿密",
    "雷德蒙德",
    "帕洛阿尔托",
    "弗里蒙特"
  ],
  "加拿大": [
    "多伦多",
    "温哥华",
    "蒙特利尔",
    "渥太华",
    "滑铁卢",
    "卡尔加里",
    "埃德蒙顿"
  ],
  "澳大利亚": [
    "悉尼",
    "墨尔本",
    "布里斯班",
    "珀斯",
    "阿德莱德",
    "堪培拉"
  ],
  "新西兰": [
    "奥克兰",
    "惠灵顿",
    "基督城",
    "达尼丁"
  ],
  "爱尔兰": [
    "都柏林",
    "科克",
    "戈尔韦",
    "利默里克"
  ],
  "德国": [
    "柏林",
    "慕尼黑",
    "汉堡",
    "法兰克福",
    "斯图加特",
    "科隆",
    "杜塞尔多夫"
  ],
  "法国": [
    "巴黎",
    "里昂",
    "图卢兹",
    "马赛",
    "里尔",
    "尼斯"
  ],
  "荷兰": [
    "阿姆斯特丹",
    "鹿特丹",
    "海牙",
    "埃因霍温",
    "代尔夫特",
    "乌得勒支"
  ],
  "比利时": [
    "布鲁塞尔",
    "安特卫普",
    "根特",
    "鲁汶"
  ],
  "瑞士": [
    "苏黎世",
    "日内瓦",
    "洛桑",
    "巴塞尔",
    "伯尔尼"
  ],
  "奥地利": [
    "维也纳",
    "格拉茨",
    "萨尔茨堡"
  ],
  "意大利": [
    "米兰",
    "罗马",
    "都灵",
    "博洛尼亚",
    "佛罗伦萨"
  ],
  "西班牙": [
    "马德里",
    "巴塞罗那",
    "瓦伦西亚",
    "塞维利亚"
  ],
  "葡萄牙": [
    "里斯本",
    "波尔图",
    "科英布拉"
  ],
  "丹麦": [
    "哥本哈根",
    "奥胡斯"
  ],
  "瑞典": [
    "斯德哥尔摩",
    "哥德堡",
    "马尔默",
    "隆德"
  ],
  "挪威": [
    "奥斯陆",
    "卑尔根",
    "特隆赫姆"
  ],
  "芬兰": [
    "赫尔辛基",
    "埃斯波",
    "坦佩雷"
  ],
  "波兰": [
    "华沙",
    "克拉科夫",
    "弗罗茨瓦夫"
  ],
  "捷克": [
    "布拉格",
    "布尔诺"
  ],
  "日本": [
    "东京",
    "大阪",
    "京都",
    "横滨",
    "名古屋",
    "福冈",
    "神户",
    "札幌"
  ],
  "韩国": [
    "首尔",
    "釜山",
    "仁川",
    "大田",
    "水原"
  ],
  "新加坡": [
    "新加坡"
  ],
  "马来西亚": [
    "吉隆坡",
    "槟城",
    "新山",
    "赛城"
  ],
  "中国香港": [
    "香港"
  ],
  "中国澳门": [
    "澳门"
  ],
  "中国台湾": [
    "台北",
    "新竹",
    "台中",
    "台南",
    "高雄"
  ],
  "中国内地": [
    "北京",
    "上海",
    "深圳",
    "广州",
    "杭州",
    "成都",
    "南京",
    "苏州",
    "武汉",
    "重庆",
    "西安",
    "天津",
    "青岛",
    "厦门"
  ],
  "印度": [
    "班加罗尔",
    "孟买",
    "新德里",
    "海得拉巴",
    "金奈",
    "浦那"
  ],
  "阿联酋": [
    "迪拜",
    "阿布扎比",
    "沙迦"
  ],
  "以色列": [
    "特拉维夫",
    "海法",
    "耶路撒冷"
  ],
  "南非": [
    "约翰内斯堡",
    "开普敦",
    "比勒陀利亚",
    "德班"
  ],
  "巴西": [
    "圣保罗",
    "里约热内卢",
    "巴西利亚"
  ],
  "墨西哥": [
    "墨西哥城",
    "瓜达拉哈拉",
    "蒙特雷"
  ]
};

export function mountReferencePanel(root) {
  const lifecycle = new AbortController();
  const signal = lifecycle.signal;
  const on = (element, event, listener) => element.addEventListener(event, listener, {signal});
  const industry = root.querySelector('#industry');
  function setOptions(select, placeholder, values) {
    select.replaceChildren(new Option(placeholder, ''));
    for (const value of values) select.add(new Option(value, value));
  }
  const subindustry = root.querySelector('#subindustry');
  const country = root.querySelector('[name="country"]');
  const city = root.querySelector('#city');
  const customCity = root.querySelector('#custom-city');
  const customCityLabel = root.querySelector('#custom-city-label');

  function updateCustomCity() {
    const custom = city.value === '__other__';
    customCityLabel.hidden = !custom;
    customCity.disabled = !custom;
    customCity.required = custom;
    if (!custom) customCity.value = '';
  }

  function updateCities() {
    setOptions(city, '请选择城市', cityOptions[country.value] || []);
    if (country.value) city.add(new Option('其他城市', '__other__'));
    city.disabled = !country.value;
    updateCustomCity();
  }

  on(country, 'change', updateCities);
  on(city, 'change', updateCustomCity);
  updateCities();


  let industries = [];
  const industryStatus = root.querySelector('#industry-status');
  industry.disabled = true;
  on(industry, 'change', () => {
    const options = industries.find(group => group.id === industry.value)?.children || [];
    setIndustryOptions(subindustry, '不限细分行业', options);
    subindustry.disabled = !options.length;
  });

  function setIndustryOptions(select, placeholder, options) {
    select.replaceChildren(new Option(placeholder, ''), ...options.map(option => new Option(option.label, option.id)));
  }

  const form = root.querySelector('#query');
  const jdField = form.elements.jd;
  const jdAttachment = root.querySelector('#jd-attachment');
  const jdPreview = root.querySelector('#jd-preview');
  const jdImageStatus = root.querySelector('#jd-image-status');
  const jdReview = root.querySelector('#jd-review');
  const jdExtracted = root.querySelector('#jd-extracted');
  const confirmJd = root.querySelector('#confirm-jd-image');
  const retryJd = root.querySelector('#retry-jd-image');
  let jdImageRequest;
  let jdImage = '';
  let jdPending = false;
  let imageVersion = 0;

  async function recognizeJd() {
    jdImageRequest?.abort();
    const request = new AbortController();
    jdImageRequest = request;
    jdReview.hidden = true;
    retryJd.hidden = true;
    jdImageStatus.textContent = '正在识别 JD 截图…';
    jdImageStatus.removeAttribute('data-error');
    try {
      const data = await requestResearch('/research/jd-image', '无法识别截图。', {jd_image: jdImage},
        AbortSignal.any([signal, request.signal]));
      if (request.signal.aborted) return;
      jdExtracted.value = data.text;
      jdReview.hidden = false;
      confirmJd.disabled = false;
      jdImageStatus.textContent = '核对识别文字后，点击「使用识别文字」更新匹配结果。';
    } catch (error) {
      if (request.signal.aborted || signal.aborted) return;
      retryJd.hidden = false;
      jdImageStatus.textContent = error.message;
      jdImageStatus.dataset.error = 'true';
    }
  }

  on(jdField, 'paste', event => {
    const item = [...event.clipboardData.items].find(entry => entry.type.startsWith('image/'));
    const file = item?.getAsFile();
    if (!file) return;
    event.preventDefault();
    if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type) || file.size > 5 * 1024 * 1024) {
      jdImageStatus.textContent = '请粘贴不超过 5 MB 的 PNG、JPEG 或 WebP 截图。';
      return;
    }
    const version = ++imageVersion;
    jdImageRequest?.abort();
    jdPending = true;
    updateSelection();
    jdAttachment.hidden = false;
    jdReview.hidden = true;
    retryJd.hidden = true;
    jdPreview.removeAttribute('src');
    jdImageStatus.textContent = '正在读取 JD 截图…';
    const reader = new FileReader();
    reader.onload = () => {
      if (signal.aborted || version !== imageVersion) return;
      jdImage = reader.result;
      jdPreview.src = jdImage;
      void recognizeJd();
    };
    reader.onerror = () => {
      if (version !== imageVersion) return;
      jdImageStatus.textContent = '截图读取失败，请重新粘贴。';
    };
    reader.readAsDataURL(file);
  });

  on(retryJd, 'click', () => void recognizeJd());
  on(jdExtracted, 'input', () => { confirmJd.disabled = !jdExtracted.value.trim(); });
  on(confirmJd, 'click', () => {
    const text = jdExtracted.value.trim();
    if (!text) return;
    jdField.value = text;
    jdPending = false;
    jdReview.hidden = true;
    jdImageStatus.textContent = '已使用识别文字更新岗位 JD。';
    scheduleCandidates();
  });
  on(root.querySelector('#remove-jd-image'), 'click', () => {
    imageVersion++;
    jdImageRequest?.abort();
    jdImage = '';
    jdPending = false;
    jdPreview.removeAttribute('src');
    jdAttachment.hidden = true;
    jdReview.hidden = true;
    jdImageStatus.removeAttribute('data-error');
    jdImageStatus.textContent = '已移除 JD 截图。';
    updateSelection();
    jdField.focus();
  });
  mountRolePicker(root, scheduleCandidates, signal);

  const candidatesMeta = root.querySelector('#candidates-meta');
  const candidatesStatus = root.querySelector('#candidates-status');
  const candidatesList = root.querySelector('#candidates-list');
  const candidateControls = root.querySelector('#candidate-controls');
  const selectionCount = root.querySelector('#selection-count');
  const generateSelected = root.querySelector('#generate-selected');
  const referenceResults = root.querySelector('#reference-results');
  const referenceHeading = root.querySelector('#reference-heading');
  const referenceStatus = root.querySelector('#reference-status');
  const referenceProgress = root.querySelector('#reference-progress');
  const progressMessage = root.querySelector('#reference-progress-message');
  const progressMeter = root.querySelector('#reference-progress-meter');
  const progressCount = root.querySelector('#reference-progress-count');
  const progressClock = root.querySelector('#reference-progress-clock');
  const generatedReferences = root.querySelector('#generated-references');
  const savedReferences = root.querySelector('#saved-references');
  const savedStatus = root.querySelector('#saved-status');
  const tierLabels = {large: '大厂', medium: '中厂', small: '小厂', unknown: '规模待核实'};
  const recognitionLabels = {public: '大众知名', industry: '行业知名'};
  const matchLabels = {project: '公开项目来源', activity: '当地活动来源', local: '当地业务来源', business: '业务来源'};
  const sourceLabels = {company_announcement: '企业公告', news: '新闻报道'};
  const COMPANY_LIMIT = 10;
  const selectedCompanies = new Map();
  const savedEntries = new Map();
  let candidateRequest;
  let candidateTimer;
  let generating = false;
  let progressRound;
  let progressStartedAt;
  let progressTimer;

  function currentFilters() {
    const data = Object.fromEntries(new FormData(form));
    return {
      role: data.role.trim(), country: data.country,
      city: data.city === '__other__' ? customCity.value.trim() : (data.city || ''),
      start: data.start && data.start_month ? `${data.start}-${data.start_month}` : '',
      end: data.end && data.end_month ? `${data.end}-${data.end_month}` : '',
      company_size: data.company_size || 'any', company_recognition: data.company_recognition || 'any',
      industry: data.industry || '',
      subindustry: data.subindustry || '', fortune_only: data.fortune_only === 'true',
      startup_only: data.startup_only === 'true', jd: data.jd.trim(),
    };
  }

  function setStatus(message, isError = false) {
    candidatesStatus.textContent = message;
    candidatesStatus.toggleAttribute('data-error', isError);
  }

  function scheduleCandidates() {
    if (signal.aborted) return;
    clearTimeout(candidateTimer);
    candidateRequest?.abort();
    selectedCompanies.clear();
    candidateControls.hidden = true;
    candidatesList.replaceChildren();
    candidatesList.scrollTop = 0;
    candidatesList.tabIndex = -1;
    candidatesMeta.textContent = '';
    updateSelection();
    candidateTimer = setTimeout(runCandidates, 300);
  }

  async function runCandidates() {
    const filters = currentFilters();
    if (!filters.role || !filters.country || !filters.city || !filters.start || !filters.end) {
      setStatus('填写岗位、地区和年月后查看企业。');
      return;
    }
    if (filters.start > filters.end) {
      setStatus('结束年月应在起始年月之后或与其相同。', true);
      return;
    }
    const request = new AbortController();
    candidateRequest = request;
    setStatus('正在查找匹配企业…');
    try {
      const result = await requestResearch('/research/candidates', '企业查询失败。', filters, request.signal);
      if (request.signal.aborted) return;
      const total = result.total.toLocaleString();
      const count = result.companies.length;
      const subject = result.scope === 'local-duty' ? '当地业务与 JD 职责匹配' : '匹配';
      const visibleLimit = result.total > count ? `，显示前 ${count} 家` : '';
      candidatesMeta.textContent = result.scope === 'role-leads'
        ? `暂无有当地业务佐证的 JD 匹配。共 ${total} 家待核线索${visibleLimit}`
        : `${subject} ${total} 家企业${visibleLimit}`;
      setStatus(result.companies.length ? '' : (result.gaps[0]?.detail || '当前条件暂无匹配企业。'));
      for (const company of result.companies) renderCompany(company);
      candidateControls.hidden = !result.companies.length;
      candidatesList.tabIndex = result.companies.length ? 0 : -1;
      updateSelection();
    } catch (error) {
      if (request.signal.aborted) return;
      setStatus(error.message || '企业查询失败，可调整条件后重试。', true);
    }
  }

  function updateSelection() {
    const count = selectedCompanies.size;
    const full = count >= COMPANY_LIMIT;
    selectionCount.textContent = `已选 ${count} / ${COMPANY_LIMIT} 家`;
    generateSelected.disabled = generating || jdPending || !count;
    generateSelected.textContent = generating ? '正在生成…' : count ? `为 ${count} 家生成参考` : '为所选企业生成';
    for (const pick of candidatesList.querySelectorAll('input[type="checkbox"]')) {
      pick.disabled = generating || (full && !pick.checked);
    }
  }

  function companySource(parent, url, label) {
    if (!url) return;
    const source = document.createElement('a');
    source.href = url;
    source.target = '_blank';
    source.rel = 'noopener noreferrer';
    source.textContent = label;
    parent.append(source);
  }

  function renderCompany(company) {
    const card = document.createElement('article');
    card.className = 'company-card';
    const picker = document.createElement('label');
    picker.className = 'company-picker';
    const pick = document.createElement('input');
    pick.type = 'checkbox';
    pick.setAttribute('aria-label', `选择 ${company.nameZh || company.name}`);
    pick.addEventListener('change', () => {
      if (pick.checked && selectedCompanies.size < COMPANY_LIMIT) {
        selectedCompanies.set(company.companyId, company);
      } else {
        pick.checked = false;
        selectedCompanies.delete(company.companyId);
      }
      if (pick.checked) card.dataset.selected = 'true';
      else delete card.dataset.selected;
      updateSelection();
    });
    const header = document.createElement('span');
    header.className = 'company-head';
    const name = document.createElement('span');
    name.className = 'name';
    name.textContent = company.nameZh || company.name;
    header.append(name);
    if (company.nameZhTranslated || !company.nameZh) {
      const nameStatus = document.createElement('span');
      nameStatus.className = 'company-name-status';
      nameStatus.textContent = company.nameZhTranslated ? '译名' : '中文名待核';
      header.append(nameStatus);
    }
    const recognition = company.recognition;
    const recognitionLabel = recognitionLabels[recognition?.level];
    const ranking = company.fortune500?.[0];
    const badges = [
      [company.sizeTier === 'unknown' ? 'pending' : 'scale', tierLabels[company.sizeTier]],
      ['fortune', ranking && `世界 500 强 · ${ranking.entity}`],
      ['recognition', recognitionLabel],
      ['startup', company.startup?.isStartup && (company.startup.stage ? `初创 · ${company.startup.stage}` : '初创')],
    ];
    for (const [kind, label] of badges) {
      if (!label) continue;
      const badge = document.createElement('span');
      badge.className = `web-tag company-tag company-tag--${kind}`;
      badge.textContent = label;
      header.append(badge);
    }
    picker.append(pick, header);
    card.append(picker);
    const business = document.createElement('p');
    business.className = 'meta company-business';
    const businessLabel = document.createElement('strong');
    businessLabel.textContent = company.businessSource ? '主要业务' : '主要业务（登记口径）';
    business.append(businessLabel, document.createTextNode(' ' + (company.mainBusiness || company.business || '待核')));
    companySource(business, company.businessSource, '业务来源');
    card.append(business);

    const match = document.createElement('p');
    match.className = 'meta company-match';
    const reason = company.matchReason;
    const matchLabel = document.createElement('strong');
    matchLabel.className = 'web-tag company-tag company-tag--match';
    matchLabel.textContent = '匹配依据';
    const score = document.createElement('span');
    score.className = 'company-match-score';
    score.textContent = `排序分 ${company.score}`;
    match.append(matchLabel);
    if (!reason?.dutyLabel) match.append(document.createTextNode('职责匹配依据暂不可用'));
    else if (reason.detail && reason.detail !== company.mainBusiness) {
      match.append(document.createTextNode(reason.detail));
    }
    if (reason?.source && reason.source !== company.businessSource) {
      companySource(match, reason.source, matchLabels[reason.kind] || '查看依据');
    }
    match.append(score);
    if (reason?.duty) {
      const duty = document.createElement('span');
      duty.className = 'company-match-duty';
      const label = document.createElement('strong');
      label.textContent = reason.dutyLabel;
      duty.append(label, document.createTextNode(` ${reason.duty}`));
      match.append(duty);
    }
    if (reason?.dutySignals?.length) {
      const signals = document.createElement('span');
      signals.className = 'company-match-note';
      signals.textContent = reason.dutySignals
        .map(signal => signal.business === signal.jd ? `共同业务对象「${signal.business}」` :
          `「${signal.business}」对应「${signal.jd}」`)
        .join(' · ');
      match.append(signals);
    }
    if (reason?.note) {
      const note = document.createElement('span');
      note.className = 'company-match-note';
      note.textContent = reason.note;
      match.append(note);
    }
    card.append(match);

    if (company.nameZh || ranking?.url || company.startup?.source) {
      const metadata = document.createElement('p');
      metadata.className = 'meta company-metadata';
      if (company.nameZh) {
        const registeredName = document.createElement('span');
        registeredName.lang = 'en';
        registeredName.textContent = company.name;
        metadata.append(registeredName);
      }
      if (ranking?.url) companySource(metadata, ranking.url, `${ranking.year} 榜单第 ${ranking.rank} 名`);
      companySource(metadata, company.startup?.source, '融资来源');
      card.append(metadata);
    }
    if (recognitionLabel) {
      const evidence = document.createElement('p');
      evidence.className = 'meta company-recognition';
      evidence.textContent = [recognition.market, recognition.period, recognition.summary].join(' · ');
      companySource(evidence, recognition.source, '知名度依据');
      card.append(evidence);
    }
    candidatesList.append(card);
  }

  async function requestResearch(path, errorMessage, body, requestSignal = signal) {
    const response = await fetch(publicPath(path), body === undefined ? {cache: 'no-store', signal: requestSignal} : {
      method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body), signal: requestSignal,
    });
    return researchJson(response, errorMessage);
  }

  async function researchJson(response, errorMessage) {
    const data = await response.json().catch(() => null);
    if (!response.ok || !data) throw new Error(data?.error || data?.message || errorMessage);
    return data;
  }

  async function requestCompanyReference(body, onStage) {
    const response = await fetch(publicPath('/research/company-reference'), {
      method: 'POST',
      headers: {'Content-Type': 'application/json', 'Accept': 'application/x-ndjson'},
      body: JSON.stringify(body),
      signal,
    });
    if (!response.ok || !response.headers.get('content-type')?.includes('application/x-ndjson')) {
      return researchJson(response, '生成失败，请重试。');
    }
    if (!response.body) throw new Error('生成进度连接中断，请重试这家企业。');
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
    let pending = '';
    try {
      while (true) {
        const {done, value} = await reader.read();
        if (done) break;
        const lines = (pending + value).split('\n');
        pending = lines.pop();
        for (const line of lines) {
          if (!line.trim()) continue;
          const event = JSON.parse(line);
          if (event.type === 'stage') onStage(event);
          if (event.type === 'error') throw new Error(event.error);
          if (event.type === 'result') return event.envelope;
        }
      }
      throw new Error('生成进度连接已关闭，可以重试这家企业。');
    } finally {
      await reader.cancel().catch(() => {});
    }
  }

  function entryProgressText(entry, includeCompany = false) {
    const company = includeCompany ? '「' + (entry.displayName || entry.name) + '」' : '这家企业';
    const {stage, project, waiting} = entry.progress || {};
    if (stage === 'reading_jd') return 'AI 正在读取岗位 JD 截图…';
    if (stage === 'checking_output') return 'AI 正在复核' + company + '的岗位覆盖和量化示例…';
    if (stage === 'writing') {
      const topic = project ? '「' + project + '」' : '';
      const action = entry.revision ? '重写重复要点' : '整理' + topic + '工作要点和量化示例';
      return (waiting ? 'AI 仍在为' : 'AI 正在为') + company + action + '…';
    }
    return 'AI 正在查找' + company + '的业务、岗位要求和公开项目…';
  }

  function updateReferenceProgress() {
    if (!progressRound) return;
    const {phase, entries} = progressRound;
    const total = entries.length;
    const active = entries.filter(entry => entry.phase === 'running');
    const processed = entries.filter(entry => entry.phase === 'ready' || entry.phase === 'failed').length;
    const reviewing = phase === 'reviewing';
    const message = reviewing ? 'AI 正在对比各家企业的工作要点和量化示例…'
      : active.length ? entryProgressText(active[0], true) + (active.length > 1 ? ' 另有 ' + (active.length - 1) + ' 家同时处理中。' : '')
      : processed === total ? '正在整理生成结果…'
      : phase === 'rewriting' ? '正在准备重写重复要点…' : '正在准备所选企业的参考…';
    if (progressMessage.textContent !== message) progressMessage.textContent = message;
    progressCount.textContent = reviewing ? '跨企业复核 · ' + total + ' 家' : '已处理 ' + processed + ' / ' + total + ' 家';
    const indeterminate = reviewing || processed === 0;
    progressMeter.toggleAttribute('data-indeterminate', indeterminate);
    if (indeterminate) {
      progressMeter.removeAttribute('aria-valuenow');
      progressMeter.removeAttribute('aria-valuemax');
    } else {
      progressMeter.setAttribute('aria-valuemax', total);
      progressMeter.setAttribute('aria-valuenow', processed);
      progressMeter.style.setProperty('--completed', (100 * processed / total) + '%');
    }
  }

  function updateProgressClock() {
    progressClock.textContent = '已等待 ' + Math.floor((performance.now() - progressStartedAt) / 1000) + ' 秒';
  }

  function decodeReference(envelope) {
    const bytes = Uint8Array.from(atob(envelope.payload), character => character.charCodeAt(0));
    const reference = JSON.parse(new TextDecoder().decode(bytes));
    if (reference.kind !== 'reference' || !Array.isArray(reference.items)) throw new Error('无法预览这份参考。');
    return reference;
  }

  function referenceKey(envelope, jd) {
    return envelope.signature + '\n' + jd;
  }

  function actionButton(text, kind, onClick) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'app-button ' + buttonVariants({variant: 'outline', size: 'sm', className: kind});
    button.dataset.variant = 'outline';
    button.textContent = text;
    button.addEventListener('click', onClick);
    return button;
  }

  function renderResult(entry) {
    const card = entry.card;
    const wasOpen = card.querySelector('details')?.open;
    const title = document.createElement('h3');
    title.textContent = entry.name;
    const status = document.createElement('p');
    status.className = 'status';
    status.setAttribute('role', 'status');
    card.replaceChildren(title);
    card.dataset.state = entry.phase;
    if (entry.phase !== 'ready') {
      status.textContent = entry.error || (entry.phase === 'running' ? entryProgressText(entry) : '等待生成');
      if (entry.phase !== 'failed') status.removeAttribute('role');
      status.toggleAttribute('data-error', entry.phase === 'failed');
      card.append(status);
      if (entry.phase === 'failed') {
        const retry = actionButton('重试这家', 'retry-reference', () => void runBatch([entry]));
        retry.disabled = generating;
        card.append(retry);
      }
      return;
    }

    const result = entry.reference;
    const context = document.createElement('p');
    context.className = 'reference-meta';
    const kind = result.refType === 'project' ? '公开项目参考' : '模拟练习';
    const project = result.project.replace(/^【示例】\s*/, '');
    context.textContent = [kind, result.role, project].join(' · ');
    card.append(context);
    const preview = document.createElement('details');
    preview.open = wasOpen ?? !entry.saved;
    const summary = document.createElement('summary');
    summary.textContent = '查看工作要点';
    const points = document.createElement('ol');
    points.className = 'reference-points';
    for (const point of result.items) {
      const item = document.createElement('li');
      const label = document.createElement('strong');
      label.textContent = point.title + '　';
      item.append(label, point.action.replace(/（示例数据：(?:示例(?:数据)?[：:]\s*)+/, '（示例数据：'));
      points.append(item);
    }
    preview.append(summary, points);
    const sources = document.createElement('div');
    sources.className = 'reference-sources';
    for (const source of (result.evidence || []).flatMap(item => item.sources || [])) {
      if (!/^https?:\/\//i.test(source.url)) continue;
      const link = document.createElement('a');
      link.href = source.url;
      link.target = '_blank';
      link.rel = 'noreferrer';
      link.textContent = sourceLabels[source.label] || source.label || '查看来源';
      sources.append(link);
    }
    if (sources.childElementCount) preview.append(sources);
    card.append(preview);

    const actions = document.createElement('div');
    actions.className = 'reference-actions';
    if (!entry.saved) {
      const saved = savedEntries.has(referenceKey(entry.envelope, entry.jd));
      const button = actionButton(saved ? '已保存' : entry.saving ? '正在保存…' : '保存参考', 'save-reference',
        () => void saveEntry(entry));
      button.disabled = saved || Boolean(entry.saving) || generating;
      actions.append(button);
    }
    const handoff = actionButton('送到简历工作台', 'handoff-reference', () => {
      const url = new URL(publicPath('/resume?area=research'), location.origin);
      url.hash = new URLSearchParams({case: JSON.stringify(entry.envelope), jd: entry.jd}).toString();
      location.href = url.href;
    });
    handoff.disabled = generating;
    actions.append(handoff);
    card.append(actions);
    if (entry.error) {
      status.textContent = entry.error;
      status.dataset.error = 'true';
      card.append(status);
    }
  }

  function createReferenceCard() {
    const card = document.createElement('article');
    card.className = 'reference-card';
    return card;
  }

  function rememberSaved(record) {
    const key = referenceKey(record.envelope, record.jd);
    if (savedEntries.has(key)) return;
    const reference = decodeReference(record.envelope);
    const entry = {
      ...record, reference, saved: true, phase: 'ready', card: createReferenceCard(),
      name: reference.companyContext.companies.join('、'),
    };
    savedEntries.set(key, entry);
    renderResult(entry);
    savedReferences.prepend(entry.card);
  }

  async function loadSaved() {
    try {
      const data = await requestResearch('/research/saved-references', '读取已保存参考失败。');
      for (const record of data.references.reverse()) rememberSaved(record);
      savedStatus.textContent = savedEntries.size ? '' : '暂无保存的参考。';
    } catch (error) {
      if (signal.aborted) return;
      savedStatus.textContent = error.message;
      savedStatus.dataset.error = 'true';
    }
  }

  async function saveEntry(entry) {
    entry.saving = true;
    entry.error = '';
    renderResult(entry);
    try {
      const saved = await requestResearch('/research/saved-references', '保存失败，请重试。', {
        envelope: entry.envelope, jd: entry.jd,
      });
      rememberSaved(saved);
      savedStatus.textContent = '';
    } catch (error) {
      entry.error = error.message || '保存失败，请重试。';
    } finally {
      entry.saving = false;
      renderResult(entry);
    }
  }

  function setGenerating(active) {
    generating = active;
    form.inert = active;
    updateSelection();
    for (const action of root.querySelectorAll('.retry-reference, .handoff-reference')) action.disabled = active;
  }


  async function generateEntries(entries, phase) {
    progressRound = {phase, entries};
    for (const entry of entries) {
      entry.phase = 'waiting';
      entry.error = '';
      entry.progress = null;
      renderResult(entry);
    }
    updateReferenceProgress();
    let cursor = 0;
    async function worker() {
      while (!signal.aborted && cursor < entries.length) {
        const entry = entries[cursor++];
        entry.phase = 'running';
        const startedAt = performance.now();
        renderResult(entry);
        updateReferenceProgress();
        try {
          const data = {...entry.request, ...(entry.revision ? {revision: entry.revision} : {})};
          const envelope = await requestCompanyReference(data, event => {
            if (event.stage === 'heartbeat') {
              if (entry.progress?.stage !== 'writing' || entry.progress.waiting || performance.now() - startedAt < 10_000) return;
              entry.progress.waiting = true;
            } else {
              entry.progress = event;
            }
            entry.card.querySelector('.status').textContent = entryProgressText(entry);
            updateReferenceProgress();
          });
          entry.reference = decodeReference(envelope);
          entry.envelope = envelope;
          entry.phase = 'ready';
          entry.revision = null;
        } catch (error) {
          if (signal.aborted) break;
          entry.phase = 'failed';
          entry.error = error.message;
        }
        renderResult(entry);
        updateReferenceProgress();
      }
    }
    await Promise.all(Array.from({length: Math.min(entries.length, 3)}, worker));
  }

  async function reviewEntries(group) {
    const ready = group.filter(entry => entry.phase === 'ready');
    if (ready.length < 2) return [];
    progressRound = {phase: 'reviewing', entries: ready};
    updateReferenceProgress();
    const {conflicts} = await requestResearch('/research/reference-review', '跨企业复核失败。', {
      references: ready.map(entry => entry.envelope),
    });
    const revisions = new Map();
    for (const conflict of conflicts) {
      const entry = ready[conflict.index];
      if (!revisions.has(entry)) revisions.set(entry, {envelope: entry.envelope, indices: [], avoid: []});
      const revision = revisions.get(entry);
      revision.indices.push(conflict.itemIndex);
      revision.avoid.push(conflict.avoid);
    }
    for (const [entry, revision] of revisions) entry.revision = revision;
    return [...revisions.keys()];
  }

  async function runBatch(entries) {
    if (generating || !entries.length) return;
    const group = entries[0].group;
    setGenerating(true);
    referenceStatus.textContent = '';
    referenceStatus.removeAttribute('data-error');
    progressStartedAt = performance.now();
    updateProgressClock();
    referenceProgress.hidden = false;
    progressTimer = setInterval(updateProgressClock, 1000);
    try {
      const pending = entries.filter(entry => !entry.reviewAgain);
      for (const entry of group.filter(entry => entry.reviewAgain)) {
        entry.phase = 'ready';
        entry.error = '';
        entry.reviewAgain = false;
        renderResult(entry);
      }
      if (pending.length) await generateEntries(pending, 'generating');
      if (signal.aborted) return;
      const conflicting = await reviewEntries(group);
      if (conflicting.length) {
        await generateEntries(conflicting, 'rewriting');
        if (signal.aborted) return;
        for (const entry of await reviewEntries(group)) {
          entry.phase = 'failed';
          entry.error = '工作或量化示例仍与本批其他企业重复，可重试相关要点。';
        }
      }
    } catch (error) {
      if (signal.aborted) return;
      for (const entry of group.filter(entry => entry.phase === 'ready')) {
        entry.phase = 'failed';
        entry.error = error.message;
        entry.reviewAgain = true;
      }
    } finally {
      setGenerating(false);
      clearInterval(progressTimer);
      progressRound = null;
      referenceProgress.hidden = true;
      if (!signal.aborted) {
        for (const entry of group) renderResult(entry);
        const completed = group.filter(entry => entry.phase === 'ready').length;
        const failures = group.length - completed;
        referenceStatus.textContent = `${completed} 家生成完成${failures ? `，${failures} 家可重试` : ''}。`;
      }
    }
  }
  on(generateSelected, 'click', () => {
    const filters = currentFilters();
    const entries = [...selectedCompanies.values()].map(company => ({
      card: createReferenceCard(), phase: 'waiting', name: company.name, displayName: company.nameZh || company.name, jd: filters.jd,
      request: {...filters, company: company.companyId},
    }));
    for (const entry of entries) {
      entry.group = entries;
      renderResult(entry);
    }
    generatedReferences.prepend(...entries.map(entry => entry.card));
    referenceResults.hidden = false;
    referenceHeading.focus({preventScroll: true});
    referenceResults.scrollIntoView({block: 'start'});
    void runBatch(entries);
  });
  on(form, 'submit', event => { event.preventDefault(); scheduleCandidates(); });
  on(form, 'change', event => {
    if (event.target.matches('select[name], input[type="checkbox"][name]')) scheduleCandidates();
  });
  on(jdField, 'input', scheduleCandidates);
  on(customCity, 'input', scheduleCandidates);
  scheduleCandidates();
  void loadSaved();
  void requestResearch('/research/industries', '行业选项加载失败，请刷新重试。').then(data => {
    industries = data.industries;
    setIndustryOptions(industry, '不限行业', industries);
    industry.disabled = false;
  }).catch(error => {
    if (!signal.aborted) industryStatus.textContent = error.message;
  });
  return () => {
    lifecycle.abort();
    candidateRequest?.abort();
    clearTimeout(candidateTimer);
    clearInterval(progressTimer);
  };
}
