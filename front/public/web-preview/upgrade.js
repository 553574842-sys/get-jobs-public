'use strict';
// Keep the old bookmark useful after the preview becomes the real workspace.
const section = location.hash.slice(1).split('?')[0];
const routes = {
  home: '/', materials: '/resume?area=materials', library: '/resume?area=library',
  compose: '/resume?area=experience', editor: '/resume?area=library',
  jobs: '/jobs', applications: '/applications', connections: '/connections', settings: '/settings',
};
if (location.protocol === 'http:' || location.protocol === 'https:') location.replace(routes[section] || '/');
else document.querySelector('#app').textContent = '请通过本机 Get Jobs Web 服务打开新版。原型可在 prototype.html 查看。';
