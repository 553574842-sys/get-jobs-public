import { publicPath } from '@/lib/api';

const SEARCH_PAGE_SIZE = 64;

function roleKey(value) {
  return value.normalize('NFKC').toLowerCase().replace(/\s+/g, '');
}

export function mountRolePicker(root, onRoleChange, signal) {
  const at = id => root.querySelector('#' + id);
  const on = (element, event, listener) => element.addEventListener(event, listener, {signal});
  const trigger = at('open-role-picker');
  const dialog = at('role-dialog');
  const search = at('role-search');
  const browser = at('role-browser');
  const familyList = at('role-families');
  const directions = at('role-directions');
  const searchView = at('role-search-view');
  const searchResults = at('role-search-results');
  const searchStatus = at('role-search-status');
  const showMore = at('role-search-more');
  const catalogStatus = at('role-catalog-status');
  const selectedName = at('role-selected-name');
  const selectedPath = at('role-selected-path');
  const roleValue = at('role-value');
  const customRole = at('custom-role');
  const customLabel = at('custom-role-label');
  const quickButtons = [...at('role-picks').querySelectorAll('button')];

  let families = [];
  let activeFamily = 0;
  let matches = [];
  let limit = SEARCH_PAGE_SIZE;
  const roles = new Map();
  const rolesByKey = new Map();

  function applyRole(name, custom = false) {
    const role = custom ? null : roles.get(name) || rolesByKey.get(roleKey(name));
    roleValue.value = name;
    selectedName.textContent = custom ? '自定义岗位' : name;
    selectedPath.textContent = role?.path || '';
    selectedPath.hidden = !role;
    if (role) activeFamily = role.familyIndex;
    customLabel.hidden = !custom;
    customRole.disabled = !custom;
    customRole.required = custom;
    for (const button of quickButtons) {
      button.setAttribute('aria-pressed', String(!custom && roleKey(button.dataset.role) === roleKey(name)));
    }
    if (dialog.open) dialog.close();
    if (custom) customRole.focus();
    onRoleChange();
  }

  function roleButton(role, showPath = false) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'role-option';
    button.dataset.role = role.name;
    if (roleKey(roleValue.value) === role.key) button.setAttribute('aria-current', 'true');
    const name = document.createElement('span');
    name.textContent = role.name;
    button.append(name);
    if (showPath) {
      const path = document.createElement('small');
      path.textContent = role.path;
      button.append(path);
    }
    return button;
  }

  function renderDirections() {
    if (!families.length) return;
    for (const button of familyList.querySelectorAll('button')) {
      button.setAttribute('aria-pressed', String(Number(button.dataset.family) === activeFamily));
    }
    const sections = families[activeFamily].directions.map(direction => {
      const section = document.createElement('section');
      const heading = document.createElement('h3');
      heading.textContent = direction.name;
      const options = document.createElement('div');
      options.className = 'role-options';
      options.append(...direction.roles.map(name => roleButton(roles.get(name))));
      section.append(heading, options);
      return section;
    });
    directions.replaceChildren(...sections);
    directions.scrollTop = 0;
    familyList.querySelector('[aria-pressed="true"]')?.scrollIntoView({block: 'nearest', inline: 'nearest'});
  }

  function renderSearch() {
    const keyword = roleKey(search.value);
    browser.hidden = Boolean(keyword) || !families.length;
    searchView.hidden = !keyword;
    if (!keyword) {
      renderDirections();
      return;
    }
    const exact = [];
    const prefix = [];
    const related = [];
    for (const role of roles.values()) {
      if (role.key === keyword) exact.push(role);
      else if (role.key.startsWith(keyword)) prefix.push(role);
      else if (role.key.includes(keyword) || role.pathKey.includes(keyword)) related.push(role);
    }
    matches = [...exact, ...prefix, ...related];
    searchResults.replaceChildren(...matches.slice(0, limit).map(role => roleButton(role, true)));
    showMore.hidden = matches.length <= limit;
    searchStatus.textContent = matches.length ? '匹配 ' + matches.length + ' 个岗位'
      : families.length ? '没有匹配的岗位，可使用「自定义岗位」。' : '';
  }

  function indexRole(name, familyIndex, direction) {
    const path = families[familyIndex].name + ' → ' + direction;
    const key = roleKey(name);
    const role = {name, path, key, pathKey: roleKey(path), familyIndex};
    roles.set(name, role);
    if (!rolesByKey.has(key)) rolesByKey.set(key, role);
  }

  async function loadCatalog() {
    try {
      const response = await fetch(publicPath('/reference-role-taxonomy.json'), {cache: 'no-store', signal});
      if (!response.ok) throw new Error();
      const data = await response.json();
      if (signal.aborted) return;
      if (!Array.isArray(data.families) || !data.families.length) throw new Error();
      families = data.families;
      familyList.replaceChildren(...families.map((family, index) => {
        for (const direction of family.directions) {
          for (const name of direction.roles) indexRole(name, index, direction.name);
        }
        const button = document.createElement('button');
        button.type = 'button';
        button.dataset.family = index;
        button.textContent = family.name;
        return button;
      }));
      const contentFamily = families.findIndex(family => family.name === '客服 / 运营');
      if (contentFamily >= 0 && !rolesByKey.has(roleKey('传媒内容运营'))) {
        indexRole('传媒内容运营', contentFamily, '内容运营');
      }
      const current = roles.get(roleValue.value) || rolesByKey.get(roleKey(roleValue.value));
      if (current && customRole.disabled) {
        selectedPath.textContent = current.path;
        selectedPath.hidden = false;
        activeFamily = current.familyIndex;
      }
      catalogStatus.hidden = true;
      if (dialog.open) renderSearch();
    } catch {
      if (!signal.aborted) catalogStatus.textContent = '岗位目录未能加载，可关闭后用常用岗位，或直接输入自定义岗位。';
    }
  }

  on(trigger, 'click', () => {
    search.value = '';
    limit = SEARCH_PAGE_SIZE;
    dialog.showModal();
    trigger.setAttribute('aria-expanded', 'true');
    renderSearch();
    search.focus();
  });
  on(at('close-role-picker'), 'click', () => dialog.close());
  on(dialog, 'click', event => {
    if (event.target === dialog) dialog.close();
    const role = event.target.closest('.role-option')?.dataset.role;
    if (role) applyRole(role);
  });
  on(dialog, 'close', () => trigger.setAttribute('aria-expanded', 'false'));
  on(familyList, 'click', event => {
    const button = event.target.closest('button[data-family]');
    if (!button) return;
    activeFamily = Number(button.dataset.family);
    renderDirections();
  });
  on(search, 'input', () => {
    limit = SEARCH_PAGE_SIZE;
    searchView.scrollTop = 0;
    renderSearch();
  });
  on(search, 'keydown', event => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    const name = search.value.trim();
    if (!name) return;
    const match = matches.find(role => role.name === name) || rolesByKey.get(roleKey(name))
      || (matches.length === 1 ? matches[0] : null);
    if (match) applyRole(match.name);
    else searchResults.querySelector('button')?.focus();
  });
  on(showMore, 'click', () => {
    const previousLimit = limit;
    limit += SEARCH_PAGE_SIZE;
    renderSearch();
    searchResults.children[previousLimit]?.focus();
  });
  on(at('custom-role-choice'), 'click', () => applyRole(customRole.value.trim(), true));
  on(customRole, 'input', () => {
    roleValue.value = customRole.value.trim();
    onRoleChange();
  });
  for (const button of quickButtons) on(button, 'click', () => applyRole(button.dataset.role));
  void loadCatalog();
}
