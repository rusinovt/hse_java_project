import { app, state, runtime, text, selectedCompany, companyPath, hasFinanceRegister, request, showSessionError, brand, actionButton } from './core.js';
import { loadCompanies } from './auth.js';
import { updateNotificationDot, refreshUnread, renderNotifications } from './notifications.js';
import { renderOrders } from './orders.js';
import { renderDetail } from './detail.js';
import { renderFinanceRegister } from './register.js';
import { renderCompany } from './team.js';
import { renderCompanies } from './companies.js';
import { renderDirectory } from './directory.js';
import { renderProfile, renderAdmin, renderAdminProfile } from './profiles.js';

export function navButton(name, section) {
    const selected = state.page === section || (section === 'orders' && state.page === 'detail');
    return `<button type="button" data-action="${section}" ${selected ? 'aria-current="page"' : ''}>${name}</button>`;
}

export function renderShell(contents) {
    const company = selectedCompany();
    app.removeAttribute('aria-busy');
    app.innerHTML = `<div class="shell"><aside class="rail">${brand()}
        <nav aria-label="Разделы кабинета">${navButton('Заказы', 'orders')}${navButton('Компании', 'companies')}
            ${hasFinanceRegister(company) ? navButton('Реестр финдиректора', 'finance-register') : ''}
            ${company?.permissions.includes('ORDERS_READ') ? navButton('Справочники', 'directory') : ''}
            ${company?.manages ? navButton('Команда и роли', 'company') : ''}${navButton('Мой профиль', 'profile')}
            ${state.profile.globalAdmin ? navButton('Профили', 'admin') : ''}
            ${navButton('Уведомления<span class="notification-dot" aria-hidden="true" hidden></span>', 'notifications')}</nav>
        <p class="footer small">${text(state.profile.email)}</p></aside><div class="canvas">
        <header class="topbar row between">
            <label class="muted small">Текущая компания<select id="workspace-company" ${state.companies.length ? '' : 'disabled'}>
            ${state.companies.length ? state.companies.map(item => `<option value="${item.id}" ${item.id === state.companyId ? 'selected' : ''}>${text(item.name)}</option>`).join('')
                : '<option>Компания не выбрана</option>'}</select></label>
            ${actionButton('Выйти', 'logout')}</header><section class="content">${contents}</section></div></div>`;
    updateNotificationDot();
    app.querySelector('#workspace-company').addEventListener('change', async event => {
        state.companyId = Number(event.target.value);
        sessionStorage.setItem('logistic.company', event.target.value);
        await page('orders');
    });
}

export function heading(context, title, button = '') {
    return `<div class="heading row between"><div><p class="eyebrow">${text(context)}</p><h1>${text(title)}</h1></div>${button}</div>`;
}

export async function page(section, id) {
    const version = ++runtime.navigation;
    const company = selectedCompany();
    const path = companyPath();
    state.page = section;
    state.selected = id ?? null;
    try {
        if (section === 'orders') {
            const orders = company?.permissions.includes('ORDERS_READ') ? await request(`${path}/orders`) : [];
            if (version === runtime.navigation) renderOrders(company, orders);
        } else if (section === 'detail') {
            const detail = await request(`${path}/orders/${id}`);
            if (version === runtime.navigation) renderDetail(company, detail);
        } else if (section === 'company') {
            const [roles, members] = await Promise.all([request(`${path}/roles`), request(`${path}/members`)]);
            if (version === runtime.navigation) renderCompany(company, roles, members);
        } else if (section === 'companies') {
            await loadCompanies();
            const archived = state.profile.globalAdmin ? await request('/api/companies/archived') : [];
            if (version === runtime.navigation) renderCompanies(archived);
        } else if (section === 'finance-register') {
            const rows = await request(`${path}/finance-register`);
            if (version === runtime.navigation) renderFinanceRegister(company, rows);
        } else if (section === 'directory') {
            const entries = await request(`${path}/directory`);
            if (version === runtime.navigation) renderDirectory(company, entries);
        } else if (section === 'admin-profile') {
            const result = await request(`/api/admin/accounts/${id}`);
            if (version === runtime.navigation) renderAdminProfile(result);
        } else if (section === 'admin') {
            const users = await request('/api/admin/accounts');
            if (version === runtime.navigation) renderAdmin(users);
        } else if (section === 'notifications') {
            const items = await request('/api/notifications/open', 'POST');
            if (version === runtime.navigation) {
                runtime.unreadCheck++;
                state.unread = false;
                renderNotifications(items);
                void refreshUnread();
            }
        } else {
            const assignments = await request('/api/account/assignments');
            if (version === runtime.navigation) renderProfile(assignments);
        }
    } catch (error) {
        if (version === runtime.navigation && !showSessionError(error)) {
            renderShell(`${heading('Кабинет', 'Раздел недоступен')}<p role="alert">${text(error.message)}</p>`);
        }
    }
}
