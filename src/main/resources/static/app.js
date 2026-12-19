'use strict';

const app = document.querySelector('#app');
const modal = document.querySelector('#modal');
const notice = document.querySelector('#notice');
const statuses = {
    NEW: 'Новый', CONFIRMED: 'Подтверждён', READY: 'Готов к рейсу', IN_TRANSIT: 'В пути',
    DELIVERED: 'Доставлен', CLOSED: 'Закрыт', CANCELLED: 'Отменён'
};
const permissionNames = {ORDERS_READ: 'Просмотр заказов', ORDERS_EDIT: 'Работа с заказами и рейсами', ORDERS_ALL: 'Все заказы компании', FINANCE: 'Финансы', APPROVE_REPLACEMENT: 'Подтверждение аннулирования выпущенного заказа'};
const state = {profile: null, companies: [], companyId: Number(sessionStorage.getItem('logistic.company')) || null, page: 'orders', selected: null, unread: false};
let csrf;
let noticeTimer;
let navigation = 0;
let unreadCheck = 0;
let lastInteraction = Date.now();

const text = value => String(value ?? '').replace(/[&<>"']/g, char => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
})[char]);
const tag = status => `<span class="pill ${text(status)}">${text(statuses[status] ?? status)}</span>`;
const formatNumber = new Intl.NumberFormat('ru-KZ', {maximumFractionDigits: 2});
const currencies = {KZT: 'Тенге (KZT)', RUB: 'Рубли (RUB)', EUR: 'Евро (EUR)', USD: 'Доллары США (USD)'};
const currencySigns = {KZT: '₸', RUB: '₽', EUR: '€', USD: '$'};
const money = (value, currency) => value == null ? '—' : `${formatNumber.format(value)} ${currencySigns[currency] ?? currencySigns.KZT}`;
const date = value => value ? value.split('-').reverse().join('.') : '—';
const transportType = domestic => domestic == null ? 'Не указан' : domestic ? 'Внутренняя' : 'Международная';
const labelOrder = id => `ЗК-${String(id).padStart(5, '0')}`;
const selectedCompany = () => state.companies.find(company => company.id === state.companyId);
const companyPath = () => `/api/companies/${state.companyId}`;
const hasFinanceRegister = company => ['ORDERS_READ', 'ORDERS_ALL', 'FINANCE'].every(key => company?.permissions.includes(key));

async function request(path, method = 'GET', body) {
    const headers = {Accept: 'application/json'};
    if (method !== 'GET') {
        if (!csrf) csrf = await request('/api/auth/csrf');
        headers[csrf.header] = csrf.token;
    }
    const formEncoded = body instanceof URLSearchParams || body instanceof FormData;
    headers['X-Tab-Session'] = sessionStorage.getItem('logistic.session') || '-';
    if (body && !formEncoded) headers['Content-Type'] = 'application/json';
    const response = await fetch(path, {method, headers, body: body && (formEncoded ? body : JSON.stringify(body))});
    const sessionId = response.headers.get('X-Tab-Session');
    if (sessionId) sessionStorage.setItem('logistic.session', sessionId);
    if (sessionId === '') sessionStorage.removeItem('logistic.session');
    if (!response.ok) {
        const problem = await response.json().catch(() => ({}));
        const error = new Error(problem.message ?? 'Ошибка запроса');
        error.status = response.status;
        throw error;
    }
    if (response.status !== 204 && response.headers.get('content-type')?.includes('application/json')) return response.json();
    if (/application\/(pdf|vnd\.openxmlformats-officedocument\.(spreadsheetml\.sheet|wordprocessingml\.document))/.test(response.headers.get('content-type') ?? '')) return response.blob();
}

function downloadFile(file, name) {
    const url = URL.createObjectURL(file);
    const link = document.createElement('a');
    link.href = url;
    link.download = name;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
}

function showNotice(message) {
    notice.textContent = message;
    clearTimeout(noticeTimer);
    noticeTimer = setTimeout(() => { notice.textContent = ''; }, 4500);
}

function showSessionError(error) {
    if (error.status === 401 && state.profile) {
        forgetSession();
        showNotice('Сеанс завершён. Войдите снова.');
        return true;
    }
    return false;
}

function forgetSession() {
    sessionStorage.removeItem('logistic.session');
    sessionStorage.removeItem('logistic.company');
    navigation++;
    unreadCheck++;
    if (modal.open) modal.close();
    Object.assign(state, {profile: null, companies: [], companyId: null, page: 'orders', selected: null, unread: false});
    csrf = undefined;
    renderAuth();
}

function brand() {
    return '<div class="brand"><span class="brand-mark" aria-hidden="true">LO</span>Logistic Only</div>';
}

function input(label, name, value = '', attributes = '') {
    return `<label>${label}<input name="${name}" value="${text(value)}" ${attributes}></label>`;
}

function actionButton(label, action, attrs = '', style = '') {
    return `<button type="button" class="btn ${style}" data-action="${action}" ${attrs}>${label}</button>`;
}

function bindForm(form, submit) {
    form.addEventListener('submit', async event => {
        event.preventDefault();
        const button = form.querySelector('button[type=submit]');
        if (button.disabled) return;
        const errorBox = form.querySelector('.form-error');
        button.disabled = true;
        errorBox.textContent = '';
        try {
            await submit(new FormData(form));
        } catch (error) {
            if (!showSessionError(error)) errorBox.textContent = error.message;
        } finally {
            button.disabled = false;
        }
    });
}

const errorBox = '<p class="form-error wide" role="alert"></p>';

function renderAuth(register = false) {
    app.removeAttribute('aria-busy');
    app.innerHTML = `<div class="auth-layout">
        <aside class="auth-aside">${brand()}<div class="auth-intro"><h1>Управление перевозками</h1>
            <p>Заказы, рейсы, команда и маржа в одном рабочем кабинете.</p></div></aside>
        <div class="auth-main"><form id="auth" class="auth-form stack">
            <h2>${register ? 'Регистрация по приглашению' : 'Вход в кабинет'}</h2>
            ${register ? input('Код приглашения', 'invitationCode', '', 'required minlength="43" maxlength="43" autocomplete="off" spellcheck="false"') : ''}
            ${register ? input('ФИО', 'fullName', '', 'required maxlength="150" autocomplete="name"') : ''}
            ${input('Email', 'email', '', 'type="email" required maxlength="190" autocomplete="username"')}
            ${input('Пароль', 'password', '', `type="password" required maxlength="72" autocomplete="${register ? 'new-password' : 'current-password'}" ${register ? 'minlength="12"' : ''}`)}
            ${register ? `<label>Тип аккаунта<select name="type"><option value="EMPLOYEE">Сотрудник</option><option value="OWNER">Владелец компании</option></select></label>
                <div id="company-name" hidden>${input('Название компании', 'companyName', '', 'maxlength="150"')}</div>` : ''}
            ${errorBox}<button type="submit" class="btn primary">${register ? 'Зарегистрироваться' : 'Войти'}</button>
            ${actionButton(register ? 'Уже есть аккаунт' : 'Зарегистрироваться по приглашению', register ? 'login' : 'register')}
            ${register ? '<p class="muted small">Укажите email и тип аккаунта из приглашения.</p>' : '<p class="muted small">Если вы забыли пароль, обратитесь к администратору.</p>'}
        </form></div></div>`;
    const form = app.querySelector('#auth');
    if (register) form.elements.type.addEventListener('change', () => {
        const owner = form.elements.type.value === 'OWNER';
        form.querySelector('#company-name').hidden = !owner;
        form.elements.companyName.required = owner;
    });
    bindForm(form, async data => {
        if (register) {
            const registration = Object.fromEntries(data);
            registration.invitationCode = registration.invitationCode.trim();
            if (registration.type === 'EMPLOYEE') delete registration.companyName;
            await request('/api/auth/register', 'POST', registration);
        }
        await request('/api/auth/login', 'POST', new URLSearchParams({email: data.get('email'), password: data.get('password')}));
        csrf = undefined;
        await loadSession();
    });
}

async function loadCompanies() {
    [state.companies, state.canCreateCompany, state.ownerAccount] = await Promise.all([
        request('/api/companies'), request('/api/companies/can-create'), request('/api/companies/owner-account')
    ]);
    if (!selectedCompany()) state.companyId = state.companies[0]?.id ?? null;
}

async function loadSession() {
    state.profile = await request('/api/account');
    if (state.profile.mustChangePassword) {
        renderPasswordChange();
        return;
    }
    await loadCompanies();
    await page('orders');
    void refreshUnread();
}

function passwordFields() {
    return input('Текущий пароль', 'oldPassword', '', 'type="password" required maxlength="72" autocomplete="current-password"')
        + input('Новый пароль', 'newPassword', '', 'type="password" required minlength="12" maxlength="72" autocomplete="new-password"');
}

async function savePassword(data) {
    await request('/api/account/password', 'POST', Object.fromEntries(data));
    forgetSession();
    showNotice('Пароль изменён. Войдите снова.');
}

function renderPasswordChange() {
    app.removeAttribute('aria-busy');
    app.innerHTML = `<div class="auth-main"><form class="auth-form stack">
        ${brand()}<h2>Замените временный пароль</h2>${passwordFields()}${errorBox}
        <button type="submit" class="btn primary">Сохранить пароль</button>${actionButton('Выйти', 'logout')}
        </form></div>`;
    bindForm(app.querySelector('form'), savePassword);
}

function navButton(name, section) {
    const selected = state.page === section || (section === 'orders' && state.page === 'detail');
    return `<button type="button" data-action="${section}" ${selected ? 'aria-current="page"' : ''}>${name}</button>`;
}

function renderShell(contents) {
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

function heading(context, title, button = '') {
    return `<div class="heading row between"><div><p class="eyebrow">${text(context)}</p><h1>${text(title)}</h1></div>${button}</div>`;
}

async function page(section, id) {
    const version = ++navigation;
    const company = selectedCompany();
    const path = companyPath();
    state.page = section;
    state.selected = id ?? null;
    try {
        if (section === 'orders') {
            const orders = company?.permissions.includes('ORDERS_READ') ? await request(`${path}/orders`) : [];
            if (version === navigation) renderOrders(company, orders);
        } else if (section === 'detail') {
            const detail = await request(`${path}/orders/${id}`);
            if (version === navigation) renderDetail(company, detail);
        } else if (section === 'company') {
            const [roles, members] = await Promise.all([request(`${path}/roles`), request(`${path}/members`)]);
            if (version === navigation) renderCompany(company, roles, members);
        } else if (section === 'companies') {
            await loadCompanies();
            const archived = state.profile.globalAdmin ? await request('/api/companies/archived') : [];
            if (version === navigation) renderCompanies(archived);
        } else if (section === 'finance-register') {
            const rows = await request(`${path}/finance-register`);
            if (version === navigation) renderFinanceRegister(company, rows);
        } else if (section === 'directory') {
            const entries = await request(`${path}/directory`);
            if (version === navigation) renderDirectory(company, entries);
        } else if (section === 'admin-profile') {
            const result = await request(`/api/admin/accounts/${id}`);
            if (version === navigation) renderAdminProfile(result);
        } else if (section === 'admin') {
            const users = await request('/api/admin/accounts');
            if (version === navigation) renderAdmin(users);
        } else if (section === 'notifications') {
            const items = await request('/api/notifications/open', 'POST');
            if (version === navigation) {
                unreadCheck++;
                state.unread = false;
                renderNotifications(items);
                void refreshUnread();
            }
        } else {
            renderProfile();
        }
    } catch (error) {
        if (version === navigation && !showSessionError(error)) {
            renderShell(`${heading('Кабинет', 'Раздел недоступен')}<p role="alert">${text(error.message)}</p>`);
        }
    }
}

function updateNotificationDot() {
    const button = app.querySelector('[data-action=notifications]');
    if (!button) return;
    button.querySelector('.notification-dot').hidden = !state.unread;
    button.setAttribute('aria-label', state.unread ? 'Уведомления, есть непрочитанные' : 'Уведомления');
}

async function refreshUnread() {
    if (!state.profile || state.profile.mustChangePassword || document.hidden) return;
    const check = ++unreadCheck;
    try {
        const unread = await request('/api/notifications/unread');
        if (check === unreadCheck) {
            state.unread = unread;
            updateNotificationDot();
        }
    } catch {
    }
}

function renderNotifications(items) {
    renderShell(`${heading('Кабинет', 'Уведомления', state.profile.globalAdmin
        ? actionButton('Отправить уведомление', 'send-notification', '', 'primary') : '')}
        <div class="stack">${items.length ? items.map(item => `<article class="panel stack">
            <div class="row between"><h2 class="notification-message">${text(item.title)}</h2>
                <time class="muted small" datetime="${text(item.createdAt)}">${text(new Date(item.createdAt).toLocaleString('ru-KZ'))}</time></div>
            <p class="notification-message">${text(item.message)}</p></article>`).join('')
            : '<p class="panel empty">Уведомлений пока нет.</p>'}</div>`);
}

function notificationForm() {
    dialogForm('Отправить уведомление',
        `<label class="wide">Получатели<select name="audience">
            <option value="ALL">Все пользователи</option><option value="COMPANY">Одна компания</option>
            <option value="USER">Пользователь по email</option></select></label>
        <label class="wide" data-notification-recipient="COMPANY" hidden>Компания<select name="companyId">
            <option value="">Выберите компанию</option>
            ${state.companies.map(company => `<option value="${company.id}">${text(company.name)}</option>`).join('')}</select></label>
        <div class="wide" data-notification-recipient="USER" hidden>${input('Email получателя', 'email', '', 'type="email" maxlength="190"')}</div>
        <div class="wide">${input('Тема', 'title', '', 'required maxlength="150"')}</div>
        <label class="wide">Текст уведомления<textarea name="message" rows="5" required maxlength="3000"></textarea></label>`,
        'Отправить', async data => {
            const payload = Object.fromEntries(data);
            if (payload.companyId) payload.companyId = Number(payload.companyId);
            const result = await request('/api/notifications', 'POST', payload);
            showNotice(`Уведомление отправлено. Получателей: ${result.recipients}`);
            void refreshUnread();
        });
    const audience = modal.querySelector('[name=audience]');
    const sync = () => {
        for (const section of modal.querySelectorAll('[data-notification-recipient]')) {
            section.hidden = section.dataset.notificationRecipient !== audience.value;
            const field = section.querySelector('input, select');
            field.disabled = section.hidden;
            field.required = !section.hidden;
        }
    };
    audience.addEventListener('change', sync);
    sync();
}

function numberCard(label, value, highlight = false) {
    return `<div class="panel number ${highlight ? 'highlight' : ''}"><span class="small">${label}</span><strong>${text(value)}</strong></div>`;
}

function renderOrders(company, orders) {
    if (!company || !company.permissions.includes('ORDERS_READ')) {
        const message = company ? 'У вашей роли пока нет доступа к заказам.' : 'Чтобы открыть рабочий кабинет, попросите владельца добавить ваш аккаунт в компанию.';
        renderShell(`${heading('Кабинет', 'Заказы')}<div class="panel empty">${message}</div>`);
        return;
    }
    const editable = company.permissions.includes('ORDERS_EDIT');
    const finance = company.permissions.includes('FINANCE');
    const active = orders.filter(order => !['CLOSED', 'CANCELLED'].includes(order.status));
    renderShell(`${heading(company.name, 'Заказы', editable ? actionButton('Новый заказ', 'new-order', '', 'primary') : '')}
        <div class="stack"><section class="numbers" aria-label="Сводка заказов">
            ${numberCard('Всего заказов', orders.length)}${numberCard('Активные', active.length, true)}
            ${numberCard('В пути', orders.filter(order => order.status === 'IN_TRANSIT').length)}
            ${numberCard('Закрытые', orders.filter(order => order.status === 'CLOSED').length)}
        </section><section class="panel" aria-label="Реестр заказов"><div class="row">
            <label class="filter">Поиск по реестру<input type="search" id="search" placeholder="Номер, клиент, перевозчик или маршрут"></label>
            <label class="filter-status">Статус<select id="status-filter"><option value="">Все статусы</option>
                ${Object.entries(statuses).map(([key, name]) => `<option value="${key}">${name}</option>`).join('')}</select></label>
            <label>Тип перевозки<select id="type-filter"><option value="">Все типы</option><option value="true">Внутренняя</option>
                <option value="false">Международная</option><option value="null">Не указан</option></select></label>
        </div><div id="orders-list"></div></section></div>`);
    const search = app.querySelector('#search');
    const filter = app.querySelector('#status-filter');
    const typeFilter = app.querySelector('#type-filter');
    const renderRows = () => {
        const query = search.value.trim().toLocaleLowerCase('ru');
        const rows = orders.filter(order => (!filter.value || order.status === filter.value)
            && (!typeFilter.value || String(order.domestic ?? null) === typeFilter.value)
            && [labelOrder(order.id), order.client, order.carriers ?? '', order.origin, order.destination].some(value => value.toLocaleLowerCase('ru').includes(query)));
        app.querySelector('#orders-list').innerHTML = rows.length ? `<div class="table-wrap"><table aria-label="Заказы компании"><thead><tr>
            <th>Заказ</th><th>Клиент</th><th>Перевозчики</th><th>Маршрут</th><th>Тип</th><th>Погрузка</th><th>Статус</th>${finance ? '<th>Ставка без НДС</th><th>Маржа</th>' : ''}
            </tr></thead><tbody>${rows.map(order => `<tr><td><button class="text-button" data-action="open-order" data-id="${order.id}">${labelOrder(order.id)}</button></td>
            <td>${text(order.client)}</td><td>${text(order.carriers || '—')}</td><td>${text(order.origin)} → ${text(order.destination)}</td><td>${transportType(order.domestic)}</td><td>${date(order.loadDate)}</td>
            <td>${tag(order.status)}</td>${finance ? `<td>${money(order.finance.incomeWithoutVat ?? order.finance.income, order.finance.currency)}</td><td>${money(order.finance.margin, order.finance.currency)}</td>` : ''}</tr>`).join('')}</tbody></table></div>`
            : `<p class="empty">${orders.length ? 'По этим условиям заказов нет.' : 'В реестре ещё нет заказов.'}</p>`;
    };
    search.addEventListener('input', renderRows);
    filter.addEventListener('change', renderRows);
    typeFilter.addEventListener('change', renderRows);
    renderRows();
}

function renderDetail(company, detail) {
    const {order, trips, nextStatuses, history, tracking, tripFinance} = detail;
    const editable = company.permissions.includes('ORDERS_EDIT') && !['CLOSED', 'CANCELLED'].includes(order.status);
    const canManageStatus = company.permissions.includes('ORDERS_EDIT');
    const canApproveCancellation = canManageStatus && (!order.documentsIssued || company.permissions.includes('APPROVE_REPLACEMENT'));
    const canRemoveTrip = editable && !order.documentsIssued && ['NEW', 'CONFIRMED'].includes(order.status);
    const finance = order.finance;
    renderShell(`${heading(company.name, labelOrder(order.id), actionButton('Все заказы', 'orders'))}
        <div class="stack"><section class="panel stack"><div class="row between"><h2>${text(order.client)}</h2>${tag(order.status)}</div>
        ${order.clientTaxId ? `<p class="muted small">ИИН/БИН/ИНН: ${text(order.clientTaxId)}</p>` : ''}
        <div class="detail-grid"><div><p class="small muted">Маршрут</p><p>${text(order.origin)} → ${text(order.destination)}</p></div>
            <div><p class="small muted">Тип перевозки</p><p>${transportType(order.domestic)}</p></div>
            <div><p class="small muted">Погрузка и выгрузка</p><p>${date(order.loadDate)} — ${date(order.deliveryDate)}</p></div>
            <div class="wide"><p class="small muted">Груз</p><p>${text(order.cargo)}</p></div></div>
        ${order.cancellationReason ? `<p class="danger">Причина отмены: ${text(order.cancellationReason)}</p>` : ''}
        ${order.pendingCancellation ? `<p class="danger">Запрошена отмена: ${text(order.pendingCancellation)}</p>` : ''}
        ${order.replacesOrderId ? `<p>Взамен заказа ${actionButton(labelOrder(order.replacesOrderId), 'open-order', `data-id="${order.replacesOrderId}"`)}</p>` : ''}
        <div class="row">${editable ? actionButton('Изменить заказ', 'edit-order') : ''}
        ${finance && canManageStatus && order.status !== 'CANCELLED' && !order.pendingCancellation ? actionButton('Скачать документ Word', 'export-word') : ''}
        ${finance && canManageStatus && order.documentsIssued && order.status !== 'CANCELLED' && !order.pendingCancellation ? actionButton('Создать замену', 'replace-order') : ''}
        ${canManageStatus ? actionButton('Временный доступ', 'delegate-order') : ''}
        ${detail.signedPdf ? actionButton('Скачать подписанный PDF', 'download-signed') : ''}
        ${nextStatuses.length ? actionButton('Изменить статус', 'change-status', '', 'primary') : ''}
        ${canManageStatus && order.pendingCancellation ? (canApproveCancellation ? actionButton('Подтвердить отмену', 'confirm-cancel', '', 'danger') : '') + actionButton('Отозвать запрос', 'undo-cancel') : ''}
        ${canApproveCancellation && order.status === 'CANCELLED' ? actionButton('Восстановить заказ', 'undo-cancel') : ''}</div></section>
        ${finance ? `<section class="numbers" aria-label="Финансы заказа">${numberCard('Ставка клиента без НДС', money(finance.incomeWithoutVat ?? finance.income, finance.currency))}
            ${numberCard('Расходы по рейсам', money(finance.expenses, finance.currency))}${numberCard('Маржа', money(finance.margin, finance.currency), true)}
            ${numberCard('Маржа, %', finance.marginPercent == null ? '—' : formatNumber.format(finance.marginPercent) + '%')}</section>
            ${finance.expenses == null ? '<p class="muted">Чтобы увидеть маржу до налогов, укажите курс для каждого рейса с другой валютой.</p>' : ''}` : ''}
        <section class="panel"><div class="row between"><h2>Рейсы</h2>${editable && !order.documentsIssued ? actionButton('Добавить рейс', 'new-trip', '', 'primary') : ''}</div>
            ${editable && !order.documentsIssued && trips.length ? '<p class="muted small">Если этапы выполняют разные перевозчики, отдельные заказы позволят рассчитать прибыль каждого этапа.</p>' : ''}
            ${trips.length ? `<div class="table-wrap"><table aria-label="Рейсы заказа"><thead><tr><th>Маршрут</th><th>Перевозчик</th><th>Водитель</th><th>ТС</th>
                ${finance ? '<th>Расход</th>' : ''}${editable ? '<th>Действия</th>' : ''}</tr></thead><tbody>
                ${trips.map(trip => `<tr><td>${text(trip.origin)} → ${text(trip.destination)}${trip.routeDetails ? `<br><span class="muted small">${text(trip.routeDetails)}</span>` : ''}</td><td>${text(trip.carrier)}${trip.carrierTaxId ? `<br><span class="muted small">${text(trip.carrierTaxId)}</span>` : ''}<br>${text(trip.carrierPhone)}</td>
                <td>${text(trip.driver)}<br>${text(trip.driverPhone)}</td><td>${text(trip.vehicle)}</td>${finance ? `<td>${money(order.domestic && trip.vatIncluded ? trip.cost / (1 + (order.vatPercent ?? 0) / 100) : trip.cost, trip.currency)}<br><span class="muted small">без НДС</span></td>` : ''}
                ${editable ? `<td><div class="row">${actionButton('Изменить', 'edit-trip', `data-id="${trip.id}"`)}
                    ${canRemoveTrip ? actionButton('Удалить', 'remove-trip', `data-id="${trip.id}"`, 'danger') : ''}</div></td>` : ''}</tr>`).join('')}
                </tbody></table></div>` : '<p class="empty">Рейсы ещё не добавлены.</p>'}</section>
        ${finance ? ratesTable(order, trips, tripFinance, canManageStatus) : ''}
        ${finance ? trackingTable(tracking, order, canManageStatus) : ''}
        <section class="panel stack"><h2>История заказа</h2><ul class="history">${history.map(event => `<li>
            <div>${text(event.detail.replace(/\b(NEW|CONFIRMED|READY|IN_TRANSIT|DELIVERED|CLOSED|CANCELLED)\b/g, match => statuses[match]))}</div>
            <div class="small muted">${text(event.actor)} · ${text(new Date(event.createdAt).toLocaleString('ru-KZ'))}</div></li>`).join('')}</ul></section></div>`);
    app.querySelector('[data-action=edit-order]')?.addEventListener('click', () => loadForm('CLIENT', entries => orderForm(order, entries)));
    const signedPath = `${companyPath()}/orders/${order.id}/signed-pdf`;
    app.querySelector('[data-action=download-signed]')?.addEventListener('click', async () => {
        try { downloadFile(await request(signedPath), `signed-order-${order.id}.pdf`); }
        catch (error) { if (!showSessionError(error)) showNotice(error.message); }
    });
    app.querySelector('[data-action=export-word]')?.addEventListener('click', () => void openDocumentForm(company, detail));
    app.querySelector('[data-action=replace-order]')?.addEventListener('click', () => dialogForm('Создать заказ взамен выпущенного',
        '<p class="wide">В новом заказе можно изменить ставку. По исходному заказу будет запрошено аннулирование.</p>'
        + input('Причина', 'reason', '', 'required maxlength="250"'), 'Создать замену', async data => {
            const result = await request(`${companyPath()}/orders/${order.id}/replacement`, 'POST', Object.fromEntries(data));
            await page('detail', result.order.id);
        }));
    app.querySelector('[data-action=delegate-order]')?.addEventListener('click', () => void delegationsForm(order));
    app.querySelector('[data-action=new-trip]')?.addEventListener('click', () => loadForm('CARRIER', entries => tripForm(order, null, entries)));
    app.querySelectorAll('[data-action=edit-trip]').forEach(button => button.addEventListener('click', () =>
        loadForm('CARRIER', entries => tripForm(order, trips.find(trip => trip.id === Number(button.dataset.id)), entries))));
    app.querySelectorAll('[data-action=trip-tracking]').forEach(button => button.addEventListener('click', () =>
        trackingForm(order, tracking.find(item => item.tripId === Number(button.dataset.id)))));
    app.querySelectorAll('[data-action=trip-payment-plan]').forEach(button => button.addEventListener('click', () => {
        const id = Number(button.dataset.id);
        void paymentPlanForm(order, trips.find(trip => trip.id === id), tracking.find(item => item.tripId === id));
    }));
    app.querySelectorAll('[data-action=trip-settlement]').forEach(button => button.addEventListener('click', () => {
        const trip = trips.find(item => item.id === Number(button.dataset.id));
        void settlementPage(order, trip, canManageStatus && order.status !== 'CANCELLED');
    }));
    app.querySelectorAll('[data-action=trip-rate]').forEach(button => button.addEventListener('click', () => {
        const id = Number(button.dataset.id);
        rateForm(order, trips.find(trip => trip.id === id), tripFinance.find(item => item.tripId === id));
    }));
    app.querySelectorAll('[data-action=remove-trip]').forEach(button => button.addEventListener('click', () => {
        const path = `${companyPath()}/orders/${order.id}/trips/${button.dataset.id}`;
        confirmation('Удалить рейс?', 'Удаление пересчитает расходы по заказу.', 'Удалить рейс', async () => {
            await request(path, 'DELETE');
            await page('detail', order.id);
        });
    }));
    app.querySelector('[data-action=change-status]')?.addEventListener('click', () => statusForm(order, nextStatuses));
    for (const [action, label, method, suffix] of [['confirm-cancel', 'Подтвердить отмену', 'POST', '/confirm'],
        ['undo-cancel', order.pendingCancellation ? 'Отозвать запрос' : 'Восстановить заказ', 'DELETE', '']]) {
        app.querySelector(`[data-action=${action}]`)?.addEventListener('click', () => confirmation(label, labelOrder(order.id), label, async () => {
            await request(`${companyPath()}/orders/${order.id}/cancellation${suffix}`, method);
            await page('detail', order.id);
        }));
    }
}

const rateText = value => {
    const raw = String(value ?? '');
    const decimal = /e/i.test(raw) ? Number(raw).toFixed(10) : raw;
    return decimal.replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '').replace('.', ',');
};

function ratesTable(order, trips, terms, editable) {
    return `<section class="panel stack"><h2>Курсы и налоги по рейсам</h2><p class="muted small">Маржа в заказе показана до налогов.</p>
        <div class="table-wrap"><table><thead><tr><th>Рейс</th><th>Курс в валюту заказа</th><th>Источник и время</th><th>НДС</th><th>КПН</th>${editable ? '<th>Действия</th>' : ''}</tr></thead>
        <tbody>${terms.map(item => {
            const trip = trips.find(candidate => candidate.id === item.tripId);
            const same = trip.currency === order.finance.currency;
            const current = item.exchangeRate != null && item.exchangeFrom === trip.currency && item.exchangeTo === order.finance.currency;
            return `<tr><td>№ ${item.tripId}</td><td>${same ? 'Одинаковая валюта' : current ? `1 ${item.exchangeFrom} = ${text(rateText(item.exchangeRate))} ${item.exchangeTo}` : 'Укажите курс'}</td>
                <td>${current ? text([item.exchangeSource, item.exchangeRecordedAt?.replace('T', ' ')].filter(Boolean).join(' · ') || '—') : '—'}</td>
                <td>${item.vatPercent == null ? '—' : formatNumber.format(item.vatPercent) + '%'}</td>
                <td>${item.incomeTaxPercent == null ? '—' : formatNumber.format(item.incomeTaxPercent) + '%'}</td>
                ${editable ? `<td>${order.status !== 'CANCELLED' ? actionButton('Настроить', 'trip-rate', `data-id="${item.tripId}"`) : '—'}</td>` : ''}</tr>`;
        }).join('')}</tbody></table></div></section>`;
}

function rateForm(order, trip, terms) {
    const same = trip.currency === order.finance.currency;
    const current = terms.exchangeFrom === trip.currency && terms.exchangeTo === order.finance.currency;
    const decimal = 'inputmode="decimal" maxlength="8" pattern="[0-9]{1,3}([,.][0-9]{1,4})?"';
    const rateFields = same ? '' : input(`Сколько ${order.finance.currency} за 1 ${trip.currency}`, 'exchangeRate', current ? rateText(terms.exchangeRate) : '',
        `inputmode="decimal" maxlength="21" pattern="[0-9]{1,10}([,.][0-9]{1,10})?" ${terms.exchangeLocked ? 'readonly' : ''}`)
        + input('Источник курса (банк или другое)', 'exchangeSource', current ? terms.exchangeSource : '', `maxlength="150" ${terms.exchangeLocked ? 'readonly' : ''}`)
        + input('Дата и время курса', 'exchangeRecordedAt', current ? terms.exchangeRecordedAt : '', `type="datetime-local" ${terms.exchangeLocked ? 'readonly' : ''}`);
    dialogForm(`Курс и налоги рейса № ${trip.id}`, rateFields
        + (order.domestic == null ? `<label>Тип перевозки<select name="domestic"><option value="">Не указан</option><option value="true" ${terms.domestic === true ? 'selected' : ''}>Внутренняя</option><option value="false" ${terms.domestic === false ? 'selected' : ''}>Международная</option></select></label>`
            + input('НДС, %', 'vatPercent', rateText(terms.vatPercent), decimal) : `<p>Тип перевозки и НДС заданы в заказе: ${transportType(order.domestic)}, ${formatNumber.format(order.vatPercent ?? 0)}%.</p>`)
        + input('КПН, %', 'incomeTaxPercent', rateText(terms.incomeTaxPercent), decimal)
        + input('Примечание к расчёту', 'financeNote', terms.financeNote, 'maxlength="500"')
        + `<p class="wide muted small">${terms.exchangeLocked ? 'Курс зафиксирован.' : 'Указанный курс фиксируется при сохранении.'} Если налог не применяется, укажите 0.</p>`, 'Сохранить', async data => {
            const payload = Object.fromEntries(data);
            for (const key of ['exchangeRate', 'vatPercent', 'incomeTaxPercent']) payload[key] = payload[key]?.replace(',', '.') || null;
            payload.exchangeRecordedAt = payload.exchangeRecordedAt || null;
            payload.domestic = order.domestic ?? (payload.domestic ? payload.domestic === 'true' : null);
            if (order.domestic != null) payload.vatPercent = order.vatPercent;
            payload.fromCurrency = trip.currency;
            payload.toCurrency = order.finance.currency;
            await request(`${companyPath()}/orders/${order.id}/trips/${trip.id}/finance`, 'PUT', payload);
            await page('detail', order.id);
        });
}

async function delegationsForm(order) {
    const path = `${companyPath()}/orders/${order.id}/delegations`;
    const version = navigation;
    try {
        const entries = await request(path);
        if (version !== navigation || modal.open) return;
        dialogForm('Временный доступ к заказу', `<div class="wide stack">${entries.map(entry => `<div class="row between">
            <span>${text(entry.email)} · до ${text(new Date(entry.expiresAt).toLocaleString('ru-RU'))}</span>
            ${actionButton('Отозвать', 'revoke-delegation', `data-id="${entry.accountId}"`, 'danger')}</div>`).join('')}</div>`
            + input('Email сотрудника', 'email', '', 'type="email" required maxlength="190"')
            + input('Часов доступа', 'hours', '24', 'type="number" min="1" max="168" required'), 'Выдать доступ', async data => {
                await request(path, 'PUT', {email: data.get('email'), hours: Number(data.get('hours'))});
                showNotice('Временный доступ выдан');
            });
        modal.querySelectorAll('[data-action=revoke-delegation]').forEach(button => button.addEventListener('click', async () => {
            try {
                await request(`${path}/${button.dataset.id}`, 'DELETE');
                button.parentElement.remove();
                showNotice('Доступ отозван');
            } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
        }));
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

async function settlementPage(order, trip, editable) {
    const version = ++navigation;
    const path = `${companyPath()}/orders/${order.id}/trips/${trip.id}/settlement`;
    const categories = {DOWNTIME: 'Простой', PENALTY: 'Штраф', OTHER: 'Прочее'};
    const directions = {CARRIER: 'Перевозчику', CUSTOMER: 'От заказчика'};
    try {
        const data = await request(path);
        if (version !== navigation) return;
        const balance = (name, value) => `<section class="panel stack"><h2>${name}</h2><p>План: ${money(value.total, 'KZT')}</p>
            <p>Учтено: ${money(value.paid, 'KZT')}${value.percent == null ? '' : ` · ${formatNumber.format(value.percent)}%`}</p>
            <p>Остаток: ${money(value.remaining, 'KZT')}</p></section>`;
        const profit = data.profit;
        renderShell(`${heading(labelOrder(order.id), `Расчёты по рейсу № ${trip.id}`, actionButton('К заказу', 'open-order', `data-id="${order.id}"`))}
            <div class="stack"><section class="panel stack"><h2>Чистая прибыль</h2>${profit ? `<div class="numbers">
                ${numberCard('Доход', money(profit.income, profit.currency))}${numberCard('Расход', money(profit.expense, profit.currency))}
                ${numberCard('НДС', money(profit.vat, profit.currency))}${numberCard('КПН', money(profit.incomeTax, profit.currency))}
                ${numberCard('Итог', money(profit.net, profit.currency), true)}</div>` : `<p>${text(data.profitPending)}</p>`}</section>
            <div class="detail-grid">${balance('Оплата от заказчика', data.customer)}${balance('Оплата перевозчику', data.carrier)}</div>
            <section class="panel stack"><div class="row between"><h2>Корректировки</h2>${editable && !order.documentsIssued ? actionButton('Добавить корректировку', 'add-adjustment') : ''}</div>
                ${data.adjustments.length ? `<ul class="history">${data.adjustments.map(item => `<li>${categories[item.category]} · клиенту ${money(item.customerAmount, order.finance.currency)} · перевозчику ${money(item.carrierAmount, trip.currency)}<br>${text(item.explanation)}</li>`).join('')}</ul>` : '<p class="muted">Корректировок нет.</p>'}</section>
            <section class="panel stack"><div class="row between"><h2>Учтённые платежи</h2>${editable ? actionButton('Учесть платёж', 'add-payment', '', 'primary') : ''}</div>
                ${data.payments.length ? `<ul class="history">${data.payments.map(item => `<li>${directions[item.direction]} · ${money(item.amountKzt, 'KZT')}</li>`).join('')}</ul>` : '<p class="muted">Платежей пока нет.</p>'}</section></div>`);
        const refresh = () => settlementPage(order, trip, editable);
        const amount = 'inputmode="decimal" required maxlength="17" pattern="-?[0-9]{1,13}([,.][0-9]{1,2})?"';
        app.querySelector('[data-action=add-adjustment]')?.addEventListener('click', () => dialogForm('Корректировка', `<label>Статья<select name="category">
            ${Object.entries(categories).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>`
            + input(`Сумма клиента, ${order.finance.currency}`, 'customerAmount', '0', amount)
            + input(`Сумма перевозчика, ${trip.currency}`, 'carrierAmount', '0', amount)
            + input('Пояснение бухгалтеру', 'explanation', '', 'required maxlength="300"'), 'Сохранить', async data => {
                const payload = Object.fromEntries(data);
                for (const key of ['customerAmount', 'carrierAmount']) payload[key] = payload[key].replace(',', '.');
                await request(`${path}/adjustments`, 'POST', payload);
                await refresh();
            }));
        app.querySelector('[data-action=add-payment]')?.addEventListener('click', () => dialogForm('Учесть фактический платёж',
            `<label>Направление<select name="direction">${Object.entries(directions).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>
             <label>Валюта платежа<select name="currency">${Object.entries(currencies).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>`
            + input('Фактическая сумма', 'amount', '', 'inputmode="decimal" required maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + dateInput('День оплаты для курса', 'paidOn', '', false)
            + input('Курс НБК на день оплаты, ₸ за единицу', 'kztPerUnit', '', 'inputmode="decimal" maxlength="21" pattern="[0-9]{1,10}([,.][0-9]{1,10})?"')
            + '<p class="wide muted small">Для платежа в тенге курс не нужен. В реестре хранится сумма в тенге.</p>', 'Учесть платёж', async data => {
                const payload = Object.fromEntries(data);
                payload.amount = payload.amount.replace(',', '.');
                payload.paidOn = isoDate(payload.paidOn);
                payload.kztPerUnit = payload.kztPerUnit ? payload.kztPerUnit.replace(',', '.') : null;
                await request(`${path}/payments`, 'POST', payload);
                await refresh();
            }));
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

function renderFinanceRegister(company, rows) {
    const today = new Date();
    const now = [today.getFullYear(), String(today.getMonth() + 1).padStart(2, '0'), String(today.getDate()).padStart(2, '0')].join('-');
    const active = row => row.orderStatus !== 'CANCELLED';
    const overdue = (due, paid) => !paid && due && due < now;
    const late = row => active(row) && (overdue(row.carrierDueDate, row.carrierPaid) || overdue(row.customerDueDate, row.customerPaid));
    const actions = `<div class="row">${company.manages ? actionButton('Юрлица и реквизиты', 'new-payer') : ''}${actionButton('Аналитика по логистам', 'finance-period')}${actionButton('Скачать реестр оплат в Excel', 'export-payments', '', 'primary')}</div>`;
    renderShell(`${heading(company.name, 'Реестр финдиректора', actions)}<div class="stack"><section class="numbers">
        ${numberCard('Просрочены оплаты', rows.filter(late).length, true)}
        ${numberCard('Ждём документы', rows.filter(row => active(row) && !row.documentsReceived).length)}
        ${numberCard('Документы не выставлены', rows.filter(row => active(row) && row.documentsReceived && !row.documentsSent).length)}</section>
        <section class="panel"><div class="row"><label class="filter">Поиск по реестру<input type="search" id="finance-search" placeholder="Номер, заказчик или перевозчик"></label>
        <label class="filter-status">Действие<select id="finance-filter"><option value="">Все рейсы</option><option value="late">Просроченные оплаты</option>
        <option value="wait">Ждём документы</option><option value="send">Выставить документы</option><option value="open">Ожидается оплата</option></select></label></div>
        <div id="finance-rows"></div></section></div>`);
    const search = app.querySelector('#finance-search');
    const filter = app.querySelector('#finance-filter');
    const payment = (due, paid, enabled) => `<span class="${enabled && overdue(due, paid) ? 'danger' : ''}">${paid ? 'Оплачено' : 'Ожидается'} · ${date(due)}</span>`;
    const renderRows = () => {
        const query = search.value.trim().toLocaleLowerCase('ru');
        const filters = {late, wait: row => active(row) && !row.documentsReceived,
            send: row => active(row) && row.documentsReceived && !row.documentsSent,
            open: row => active(row) && (!row.carrierPaid || !row.customerPaid)};
        const visible = rows.filter(row => (!filter.value || filters[filter.value](row)) &&
            [labelOrder(row.orderId), String(row.tripId), row.client, row.carrier].some(value => value.toLocaleLowerCase('ru').includes(query)));
        app.querySelector('#finance-rows').innerHTML = visible.length ? `<div class="table-wrap"><table aria-label="Рейсы и расчёты"><thead><tr>
            <th>Заказ / рейс</th><th>Дата заявки</th><th>Заказчик</th><th>Перевозчик</th><th>Статус</th><th>Документы от перевозчика</th>
            <th>Документы заказчику</th><th>Оплата перевозчику</th><th>Оплата заказчика</th></tr></thead><tbody>${visible.map(row => `<tr>
            <td><button class="text-button" data-action="open-order" data-id="${row.orderId}">${labelOrder(row.orderId)}</button><br>Рейс № ${row.tripId}</td>
            <td>${text(new Date(row.orderCreatedAt).toLocaleDateString('ru-RU'))}</td><td>${text(row.client)}</td><td>${text(row.carrier)}</td>
            <td>${tag(row.orderStatus)}</td><td>${date(row.documentsReceived)}</td><td>${date(row.documentsSent)}</td>
            <td>${payment(row.carrierDueDate, row.carrierPaid, active(row))}</td><td>${payment(row.customerDueDate, row.customerPaid, active(row))}</td></tr>`).join('')}</tbody></table></div>`
            : '<p class="empty">Подходящих рейсов нет.</p>';
    };
    search.addEventListener('input', renderRows);
    filter.addEventListener('change', renderRows);
    renderRows();
    app.querySelector('[data-action=new-payer]')?.addEventListener('click', () => void entityForm());
    app.querySelector('[data-action=export-payments]').addEventListener('click', () => void exportPaymentsForm());
    app.querySelector('[data-action=finance-period]').addEventListener('click', () => dialogForm('Аналитика по логистам',
        '<p class="wide">Закрытые рейсы за период по дате создания заказа. Прибыль сгруппирована по валютам, оплаты указаны в тенге.</p>'
        + dateInput('С даты', 'from', '') + dateInput('По дату', 'to', ''), 'Показать', async data => {
            const query = new URLSearchParams({from: isoDate(data.get('from')), to: isoDate(data.get('to'))});
            const totals = await request(`${companyPath()}/finance-register/period?${query}`);
            renderShell(`${heading(company.name, 'Аналитика по логистам', `<div class="row">${actionButton('К реестру', 'finance-register')}${actionButton('Скачать Excel', 'period-export', '', 'primary')}</div>`)}
                <section class="panel"><p>${date(isoDate(data.get('from')))} — ${date(isoDate(data.get('to')))}</p>
                ${totals.length ? `<div class="table-wrap"><table><thead><tr><th>Логист</th><th>Валюта</th><th>Рейсов</th><th>С рассчитанной прибылью</th><th>Чистая прибыль</th><th>Учтено от клиентов, ₸</th><th>Учтено перевозчикам, ₸</th></tr></thead>
                    <tbody>${totals.map(row => `<tr><td>${text(row.logistician)}</td><td>${row.currency}</td><td>${row.trips}</td><td>${row.calculated}</td>
                    <td>${money(row.calculated ? row.net : null, row.currency)}</td><td>${money(row.customerPaidKzt, 'KZT')}</td><td>${money(row.carrierPaidKzt, 'KZT')}</td></tr>`).join('')}</tbody></table></div>` : '<p class="empty">Закрытых рейсов за период нет.</p>'}</section>`);
            app.querySelector('[data-action=period-export]').addEventListener('click', async () => {
                try { downloadFile(await request(`${companyPath()}/finance-register/period/export?${query}`), 'Аналитика по логистам.xlsx'); }
                catch (error) { if (!showSessionError(error)) showNotice(error.message); }
            });
        }));
}

async function entityForm() {
    const path = `${companyPath()}/legal-entities`;
    const version = navigation;
    try {
        const entities = await request(path);
        if (version !== navigation || modal.open) return;
        dialogForm('Юрлица и реквизиты', `<label>Организация<select name="entityId"><option value="">Новое юрлицо</option>
            ${entities.map(entity => `<option value="${entity.id}">${text(entity.name)}</option>`).join('')}</select></label>`
            + input('Юридическое название', 'name', '', 'required maxlength="150"') + input('ИИН/БИН/ИНН', 'taxId', '', 'maxlength="24"')
            + input('Юридический адрес', 'legalAddress', '', 'maxlength="300"')
            + '<label class="wide">Банковские реквизиты<textarea rows="4" maxlength="500" name="bankDetails"></textarea></label>', 'Сохранить', async data => {
                const {entityId, ...payload} = Object.fromEntries(data);
                await request(entityId ? `${path}/${entityId}` : path, entityId ? 'PUT' : 'POST', payload);
                showNotice('Реквизиты сохранены');
            });
        const fields = modal.querySelector('form').elements;
        fields.entityId.addEventListener('change', () => {
            const entity = entities.find(entry => entry.id === Number(fields.entityId.value));
            for (const key of ['name', 'taxId', 'legalAddress', 'bankDetails']) fields.namedItem(key).value = entity?.[key] ?? '';
        });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

async function exportPaymentsForm() {
    const path = companyPath();
    const version = navigation;
    try {
        const entities = await request(`${path}/legal-entities`);
        if (version !== navigation || modal.open) return;
        dialogForm('Выгрузить оплаты перевозчикам', '<p class="wide">Выгрузка включает закрытые рейсы с полученными документами перевозчика и выставленными документами заказчику.</p>'
            + '<div class="wide stack"><p>Оставьте выбор пустым для выгрузки по всем юрлицам.</p>'
            + entities.map(entity => `<label class="row"><input type="checkbox" name="payer" value="${entity.id}">${text(entity.name)}</label>`).join('')
            + '</div>', 'Скачать Excel', async data => {
                const file = await request(`${path}/finance-register/export`, 'POST', {payerIds: data.getAll('payer').map(Number)});
                downloadFile(file, 'Реестр оплат перевозчикам.xlsx');
            });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

async function openDocumentForm(company, detail) {
    const version = navigation;
    try {
        const entities = await request(`${companyPath()}/legal-entities`);
        if (version === navigation && !modal.open) documentForm(company, detail, entities);
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

function documentForm(company, {order, trips, tracking}, entities) {
    const kinds = {INVOICE: 'Счёт на оплату', REQUEST: 'Договор-заявка на перевозку', RETURN: 'Возврат поставщику'};
    const tripOptions = trips.map(trip => `<option value="${trip.id}">№ ${trip.id} · ${text(trip.carrier)}</option>`).join('');
    const requestFields = {customerContact: ['Телефон заказчика',150], loadAddress: ['Адрес погрузки',300], loadContact: ['Контакт погрузки',150],
        unloadingAddress: ['Адрес доставки',300], unloadContact: ['Контакт выгрузки',150], vehicleType: ['Тип ТС',80], vehicleMake: ['Марка ТС',80],
        trailerPlate: ['Госномер прицепа',40], driverTaxId: ['ИИН водителя',24], deliveryPeriod: ['Срок доставки, календарные дни',50],
        carrierDetails: ['Дополнительные реквизиты перевозчика',500]};
    const wordFields = {
        INVOICE: {paymentNotice: ['Примечание к оплате', 1000], buyerAddress: ['Адрес покупателя', 300],
            beneficiaryBank: ['Банк бенефициара', 150], iban: ['ИИК', 42], bic: ['БИК', 11], kbe: ['КБе', 3], knp: ['КНП', 4],
            signer: ['ФИО исполнителя', 150]},
        REQUEST: {customerEmail: ['Email заказчика', 150], loadPhone: ['Телефон погрузки', 40], unloadPhone: ['Телефон выгрузки', 40],
            cargoPlaces: ['Количество мест', 40], cargoWeight: ['Вес, т', 40], cargoVolume: ['Объём, м³', 40],
            paymentTerms: ['Условия оплаты', 1000], extraTerms: ['Дополнительные условия', 3500],
            duties: ['Права и обязанности сторон', 3500], liability: ['Ответственность сторон', 3500],
            settlementTerms: ['Порядок расчётов', 3500], otherTerms: ['Прочие условия', 3500],
            carrierSigner: ['ФИО директора перевозчика', 150], customerSigner: ['ФИО директора заказчика', 150]},
        RETURN: {vatAmount: ['Сумма НДС', 40]},
    };
    const fieldMarkup = fields => Object.entries(fields).map(([key, [title, length]]) =>
        length >= 500 ? `<label class="wide">${title}<textarea name="${key}" rows="3" maxlength="${length}"></textarea></label>`
            : input(title, key, key === 'bic' ? company.bic : '', `maxlength="${length}"`)).join('');
    const today = new Intl.DateTimeFormat('sv-SE', {timeZone: 'Asia/Almaty'}).format(new Date());
    dialogForm('Документ Word', `<label>Документ<select name="kind">${Object.entries(kinds).map(([key, title]) =>
        `<option value="${key}">${title}</option>`).join('')}</select></label>`
        + `<label>Наше юрлицо<select name="entityId"><option value="">Заполнить вручную</option>
            ${entities.map(entity => `<option value="${entity.id}">${text(entity.name)}</option>`).join('')}</select></label>`
        + input('Номер документа', 'number', labelOrder(order.id), 'required maxlength="60"') + dateInput('Дата документа', 'date', today)
        + input('Юридическое название компании', 'companyName', company.name, 'required maxlength="150"')
        + input('ИИН/БИН/ИНН компании', 'companyTaxId', '', 'maxlength="24"')
        + input('Адрес компании', 'companyAddress', '', 'maxlength="300"')
        + input('Сумма прописью', 'amountWords', '', 'maxlength="250"')
        + `<div class="wide form-grid" data-document-field="invoice">${input('Договор', 'basis', '', 'maxlength="250"')}
            ${fieldMarkup(wordFields.INVOICE)}</div>
        <div class="wide form-grid" data-document-field="request"><label>Рейс<select name="tripId"><option value="">Выберите рейс</option>${tripOptions}</select></label>
        ${trips.length ? '' : '<p class="wide muted">Чтобы скачать договор-заявку, добавьте рейс.</p>'}
        <details class="wide"><summary>Контакты, реквизиты и условия договора</summary><div class="form-grid">
        ${fieldMarkup(requestFields)}${fieldMarkup(wordFields.REQUEST)}
        <label class="wide">Банковские реквизиты заказчика<textarea name="bankDetails" rows="3" maxlength="500"></textarea></label>
        <label class="wide">Условия перевозки<textarea name="terms" rows="4" maxlength="3500"></textarea></label></div></details></div>
        <div class="wide form-grid" data-document-field="return">
        ${input('Основание', 'basis', '', 'maxlength="250"')}${input('Товар', 'item', order.cargo, 'maxlength="250"')}
        ${input('Количество', 'quantity', '', 'type="number" min="0.01" step="0.001"')}
        ${input('Единица измерения', 'unit', '', 'maxlength="24"')}
        ${input('Цена за единицу', 'unitPrice', '', 'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')}
        ${fieldMarkup(wordFields.RETURN)}</div><p class="wide muted small">Данные заказа и рейса подставятся в файл автоматически. Файл можно отредактировать в Word.</p>`, 'Скачать Word', async data => {
        const payload = Object.fromEntries(data);
        delete payload.entityId;
        payload.wordFields = {};
        for (const key of [...Object.keys(wordFields[payload.kind]), 'amountWords', 'item']) {
            if (!data.has(key)) continue;
            payload.wordFields[key] = payload[key];
            delete payload[key];
        }
        if (payload.kind === 'REQUEST') {
            payload.requestFields = {};
            for (const key of Object.keys(requestFields)) {
                payload.requestFields[key] = payload[key];
                delete payload[key];
            }
        }
        payload.date = isoDate(payload.date);
        if (payload.tripId) payload.tripId = Number(payload.tripId);
        if (payload.unitPrice) payload.unitPrice = payload.unitPrice.replace(',', '.');
        const file = await request(`${companyPath()}/orders/${order.id}/documents/word`, 'POST', payload);
        downloadFile(file, `${kinds[payload.kind]} ${labelOrder(order.id)}.docx`);
    });
    const selector = modal.querySelector('[name=kind]');
    const update = () => {
        const active = {invoice: selector.value === 'INVOICE', request: selector.value === 'REQUEST', return: selector.value === 'RETURN'};
        for (const section of modal.querySelectorAll('[data-document-field]')) {
            section.hidden = !active[section.dataset.documentField];
            for (const field of section.querySelectorAll('input, select, textarea')) {
                field.disabled = section.hidden;
                field.required = !section.hidden && ['tripId', 'quantity', 'unit', 'unitPrice'].includes(field.name);
            }
        }
    };
    selector.addEventListener('change', update);
    const fields = modal.querySelector('form').elements;
    const applyEntity = () => {
        const entity = entities.find(item => item.id === Number(fields.entityId.value));
        if (!entity) return;
        fields.companyName.value = entity.name;
        fields.companyTaxId.value = entity.taxId;
        fields.companyAddress.value = entity.legalAddress;
        fields.bankDetails.value = entity.bankDetails;
        const bankLines = entity.bankDetails.split(/\r?\n/);
        const bankField = name => bankLines.find(line => line.toUpperCase().startsWith(name))?.slice(name.length).replace(/^\s*[:–-]?\s*/, '') ?? '';
        fields.beneficiaryBank.value = bankField('БАНК') || (bankLines.length === 1 ? bankLines[0] : '');
        fields.iban.value = bankField('ИИК') || bankField('IBAN');
        fields.bic.value = bankField('БИК') || company.bic || '';
        fields.kbe.value = bankField('КБЕ');
        fields.knp.value = bankField('КНП');
    };
    fields.entityId.addEventListener('change', applyEntity);
    fields.tripId.addEventListener('change', () => {
        const payer = tracking.find(item => item.tripId === Number(fields.tripId.value))?.payerId;
        if (payer) { fields.entityId.value = String(payer); applyEntity(); }
    });
    if (entities.length === 1) {
        fields.entityId.value = String(entities[0].id);
        applyEntity();
    }
    if (trips.length === 1) {
        fields.tripId.value = String(trips[0].id);
        fields.tripId.dispatchEvent(new Event('change'));
    }
    update();
}

function trackingTable(tracking, order, editable) {
    return `<section class="panel"><h2>Документы и оплаты</h2><div class="table-wrap"><table aria-label="Документы и оплаты рейсов">
        <thead><tr><th>Рейс</th><th>Получено от перевозчика</th><th>Выставлено заказчику</th><th>Оплата перевозчику</th><th>Оплата заказчика</th><th>Действия</th></tr></thead>
        <tbody>${tracking.map(item => `<tr><td>№ ${item.tripId}</td><td>${date(item.documentsReceived)}</td><td>${date(item.documentsSent)}</td>
            <td>${item.carrierPaid ? 'Оплачено' : 'Ожидается'} · ${date(item.carrierDueDate)}${item.carrierBankDays == null ? '' : ` · ${item.carrierBankDays} банк. дн.`}</td>
            <td>${item.customerPaid ? 'Оплачено' : 'Ожидается'} · ${date(item.customerDueDate)}${item.customerBankDays == null ? '' : ` · ${item.customerBankDays} банк. дн.`}</td>
            <td><div class="row">${actionButton('Расчёты', 'trip-settlement', `data-id="${item.tripId}"`)}
            ${editable && order.status !== 'CANCELLED' ? actionButton('Изменить', 'trip-tracking', `data-id="${item.tripId}"`)
                + actionButton('Данные для Excel', 'trip-payment-plan', `data-id="${item.tripId}"`) : ''}</div></td></tr>`).join('')}</tbody></table></div></section>`;
}

async function paymentPlanForm(order, trip, item) {
    const path = companyPath();
    const version = navigation;
    try {
        const entities = await request(`${path}/legal-entities`);
        if (navigation !== version || modal.open) return;
        dialogForm(`Данные оплаты рейса № ${trip.id}`, `<label>Наша организация<select name="payerId"><option value="">Не выбрана</option>
            ${entities.map(entity => `<option value="${entity.id}" ${item.payerId === entity.id ? 'selected' : ''}>${text(entity.name)}</option>`).join('')}</select></label>`
            + input('Расчётный счёт перевозчика', 'carrierAccount', item.carrierAccount, 'maxlength="42"')
            + input('БИК / SWIFT перевозчика', 'carrierSwift', item.carrierSwift, 'maxlength="11"')
            + input('Плановая сумма в тенге', 'paymentPlanKzt', String(item.paymentPlanKzt ?? '').replace('.', ','),
                'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + input('Плановая сумма от клиента, ₸', 'customerPlanKzt', String(item.customerPlanKzt ?? '').replace('.', ','),
                'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + '<p class="wide muted small">Если сумма не указана, реестр возьмёт ставку перевозчика в тенге. Для ставки в другой валюте укажите согласованную сумму в тенге.</p>',
            'Сохранить', async data => {
                const payload = Object.fromEntries(data);
                payload.payerId = payload.payerId ? Number(payload.payerId) : null;
                payload.paymentPlanKzt = payload.paymentPlanKzt ? payload.paymentPlanKzt.replace(',', '.') : null;
                payload.customerPlanKzt = payload.customerPlanKzt ? payload.customerPlanKzt.replace(',', '.') : null;
                await request(`${path}/orders/${order.id}/trips/${trip.id}/payment-plan`, 'PUT', payload);
                await page('detail', order.id);
            });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

function trackingForm(order, item) {
    dialogForm(`Документы и оплаты рейса № ${item.tripId}`,
        dateInput('Документы получены', 'documentsReceived', item.documentsReceived, false)
        + dateInput('Документы выставлены', 'documentsSent', item.documentsSent, false)
        + dateInput('Срок оплаты перевозчику', 'carrierDueDate', item.carrierDueDate, false)
        + dateInput('Срок оплаты заказчика', 'customerDueDate', item.customerDueDate, false)
        + input('Банковских дней перевозчику', 'carrierBankDays', item.carrierBankDays, 'type="number" min="0" max="365"')
        + input('Банковских дней заказчику', 'customerBankDays', item.customerBankDays, 'type="number" min="0" max="365"')
        + dateInput('От какой даты считать срок перевозчика', 'carrierBase', '', false)
        + dateInput('От какой даты считать срок заказчика', 'customerBase', '', false)
        + actionButton('Посчитать срок перевозчика', 'carrier-calculate') + actionButton('Посчитать срок заказчика', 'customer-calculate')
        + `<label class="row"><input type="checkbox" name="carrierPaid" ${item.carrierPaid ? 'checked' : ''}>Перевозчику оплачено</label>
            <label class="row"><input type="checkbox" name="customerPaid" ${item.customerPaid ? 'checked' : ''}>Заказчик оплатил</label>`, 'Сохранить', async data => {
            const payload = Object.fromEntries(data);
            delete payload.carrierBase;
            delete payload.customerBase;
            for (const name of ['documentsReceived', 'documentsSent', 'carrierDueDate', 'customerDueDate']) payload[name] = isoDate(payload[name]);
            for (const name of ['carrierBankDays', 'customerBankDays']) payload[name] = payload[name] === '' ? null : Number(payload[name]);
            payload.carrierPaid = data.has('carrierPaid');
            payload.customerPaid = data.has('customerPaid');
            await request(`${companyPath()}/orders/${order.id}/trips/${item.tripId}/tracking`, 'PUT', payload);
            await page('detail', order.id);
        });
    const form = modal.querySelector('form');
    for (const prefix of ['carrier', 'customer']) {
        form.querySelector(`[data-action=${prefix}-calculate]`).addEventListener('click', () => {
            const base = form.elements.namedItem(`${prefix}Base`);
            const documentDate = form.elements.namedItem(prefix === 'carrier' ? 'documentsReceived' : 'documentsSent');
            const days = form.elements.namedItem(`${prefix}BankDays`);
            const start = base.value ? base : documentDate;
            if (!start.value || !start.checkValidity() || days.value === '' || !days.checkValidity()) {
                form.querySelector('.form-error').textContent = 'Укажите дату отсчёта и число банковских дней';
                return;
            }
            const iso = isoDate(start.value);
            const deadline = new Date(`${iso}T00:00:00Z`);
            if (!Number.isFinite(deadline.getTime()) || deadline.toISOString().slice(0, 10) !== iso) {
                form.querySelector('.form-error').textContent = 'Проверьте дату отсчёта';
                return;
            }
            let remaining = Number(days.value);
            while (remaining > 0) {
                deadline.setUTCDate(deadline.getUTCDate() + 1);
                if (![0, 6].includes(deadline.getUTCDay())) remaining--;
            }
            form.elements.namedItem(`${prefix}DueDate`).value = date(deadline.toISOString().slice(0, 10));
            form.querySelector('.form-error').textContent = '';
        });
    }
}

function dialogForm(title, content, submitLabel, save, danger = false) {
    modal.innerHTML = `<div class="row between"><h2 id="modal-title">${text(title)}</h2>${actionButton('Закрыть', 'close-modal')}</div>
        <form class="form-grid">${content}${errorBox}
        <div class="wide"><button class="btn ${danger ? 'danger' : 'primary'}" type="submit">${text(submitLabel)}</button></div></form>`;
    bindForm(modal.querySelector('form'), async data => {
        await save(data);
        if (modal.open) modal.close();
    });
    for (const field of modal.querySelectorAll('input[inputmode=decimal]')) {
        field.addEventListener('input', () => {
            if (!field.value.includes('.')) return;
            const caret = field.selectionStart;
            field.value = field.value.replaceAll('.', ',');
            field.setSelectionRange(caret, caret);
        });
    }
    const vehicle = modal.querySelector('[name=vehicle]');
    vehicle?.addEventListener('input', () => {
        const caret = vehicle.selectionStart;
        vehicle.value = vehicle.value.toUpperCase();
        vehicle.setSelectionRange(caret, caret);
    });
    modal.showModal();
}

function confirmation(title, description, label, save) {
    dialogForm(title, `<p class="wide">${text(description)}</p>`, label, save, true);
}

function amountFields(label, name, value, currency = 'KZT', vatIncluded = false) {
    return input(label, name, String(value ?? 0).replace('.', ','), 'inputmode="decimal" required maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
        + `<label>Валюта<select name="currency">${Object.entries(currencies).map(([code, title]) => `<option value="${code}" ${code === currency ? 'selected' : ''}>${title}</option>`).join('')}</select></label>`
        + `<label>НДС<select name="vatIncluded"><option value="false">Без НДС</option><option value="true" ${vatIncluded ? 'selected' : ''}>С НДС</option></select></label>`;
}

function payloadForAmount(data, name) {
    const payload = Object.fromEntries(data);
    if (name in payload) {
        payload[name] = payload[name].replace(',', '.');
        payload.vatIncluded = payload.vatIncluded === 'true';
    }
    return payload;
}

const isoDate = value => value ? value.split('.').reverse().join('-') : null;

function dateInput(label, name, value, required = true) {
    return input(label, name, value ? date(value) : '', `placeholder="ДД.ММ.ГГГГ" ${required ? 'required' : ''} maxlength="10" pattern="[0-9]{2}\\.[0-9]{2}\\.[0-9]{4}"`);
}

async function loadForm(kind, render) {
    const version = navigation;
    try {
        const entries = await request(`${companyPath()}/directory?kind=${kind}`);
        if (version === navigation && !modal.open) render(entries);
    } catch (error) {
        if (error.status === 403 && version === navigation && !modal.open) render([]);
        else if (!showSessionError(error)) showNotice(error.message);
    }
}

function directoryField(label, name, value, id, entries) {
    const current = entries.find(entry => entry.id === id);
    return input(label, name, current ? directoryLabel(current) : value, 'required maxlength="180" list="directory-options"')
        + `<datalist id="directory-options">${entries.map(entry => `<option value="${text(directoryLabel(entry))}"></option>`).join('')}</datalist>`;
}

const directoryLabel = entry => `${entry.legalName} · ${entry.taxId}`;

function linkCounterparty(payload, name, entries) {
    const entry = entries.find(item => directoryLabel(item) === payload[name]);
    if (entry) {
        payload[name] = entry.legalName;
        payload[`${name}Id`] = entry.id;
        if (name === 'carrier' && !payload.carrierPhone) payload.carrierPhone = entry.phone;
    }
}

function orderForm(order, entries) {
    const path = `${companyPath()}/orders${order ? `/${order.id}` : ''}`;
    const rules = 'required maxlength="150"';
    const finance = selectedCompany().permissions.includes('FINANCE');
    const locked = Boolean(order?.documentsIssued);
    dialogForm(order ? 'Изменить заказ' : 'Новый заказ',
        directoryField('Клиент', 'client', order?.client, order?.clientId, entries) + input('Груз', 'cargo', order?.cargo, 'required maxlength="250"')
        + input('Откуда', 'origin', order?.origin, rules) + input('Куда', 'destination', order?.destination, rules)
        + dateInput('Дата погрузки', 'loadDate', order?.loadDate)
        + dateInput('Дата выгрузки', 'deliveryDate', order?.deliveryDate)
        + (locked ? '' : `<label>Тип перевозки<select name="domestic" required>
            <option value="">Выберите тип</option><option value="true" ${order?.domestic === true ? 'selected' : ''}>Внутренняя</option>
            <option value="false" ${order?.domestic === false ? 'selected' : ''}>Международная</option></select></label>`)
        + (finance && !locked ? input('НДС, %', 'vatPercent', rateText(order?.vatPercent), 'inputmode="decimal" maxlength="8" pattern="[0-9]{1,3}([,.][0-9]{1,4})?"') : '')
        + (finance && !locked ? amountFields('Ставка клиента', 'income', order?.finance?.income, order?.finance?.currency, order?.finance?.vatIncluded) : ''),
        'Сохранить заказ', async data => {
            const payload = payloadForAmount(data, 'income');
            if (data.has('domestic')) payload.domestic = data.get('domestic') === 'true';
            if (data.has('vatPercent')) payload.vatPercent = payload.domestic ? data.get('vatPercent').replace(',', '.') : '0';
            linkCounterparty(payload, 'client', entries);
            for (const name of ['loadDate', 'deliveryDate']) payload[name] = isoDate(payload[name]);
            const result = await request(path, order ? 'PUT' : 'POST', payload);
            await page('detail', result.order.id);
            showNotice('Заказ сохранён');
        });
    const type = modal.querySelector('[name=domestic]');
    const vat = modal.querySelector('[name=vatPercent]');
    if (vat) {
        const sync = () => {
            vat.closest('label').hidden = type.value !== 'true';
            vat.required = type.value === 'true';
            vat.disabled = type.value !== 'true';
        };
        type.addEventListener('change', sync);
        sync();
    }
}

function tripForm(order, trip, entries) {
    const path = `${companyPath()}/orders/${order.id}/trips${trip ? `/${trip.id}` : ''}`;
    const rules = 'required maxlength="150"';
    dialogForm(trip ? 'Изменить рейс' : 'Добавить рейс',
        input('Откуда', 'origin', trip?.origin ?? order.origin, rules) + input('Куда', 'destination', trip?.destination ?? order.destination, rules)
        + directoryField('Перевозчик', 'carrier', trip?.carrier, trip?.carrierId, entries) + input('Водитель', 'driver', trip?.driver, rules)
        + input('Телефон перевозчика', 'carrierPhone', trip?.carrierPhone, 'type="tel" maxlength="40"')
        + input('Телефон водителя', 'driverPhone', trip?.driverPhone, 'type="tel" maxlength="40"')
        + input('Госномер ТС', 'vehicle', trip?.vehicle, 'required maxlength="40" autocapitalize="characters"')
        + input('Уточнение маршрута', 'routeDetails', trip?.routeDetails, 'maxlength="500"')
        + (order.finance ? amountFields('Ставка перевозчика', 'cost', trip?.cost, trip?.currency ?? order.finance.currency, trip?.vatIncluded) : ''),
        'Сохранить рейс', async data => {
            const payload = payloadForAmount(data, 'cost');
            linkCounterparty(payload, 'carrier', entries);
            await request(path, trip ? 'PUT' : 'POST', payload);
            await page('detail', order.id);
            showNotice('Рейс сохранён');
        });
}

function statusForm(order, choices) {
    const path = `${companyPath()}/orders/${order.id}/status`;
    dialogForm('Изменить статус', `<label>Новый статус<select name="status">${choices.map(status =>
        `<option value="${status}">${status === 'CANCELLED' ? 'Запросить отмену' : statuses[status]}</option>`).join('')}</select></label>
        <div id="cancel-reason" hidden>${input('Причина отмены', 'reason', '', 'maxlength="250"')}</div>`, 'Сохранить', async data => {
        const status = data.get('status');
        await request(path, 'PATCH', {status, reason: status === 'CANCELLED' ? data.get('reason') : null});
        await page('detail', order.id);
        showNotice('Статус обновлён');
    });
    const status = modal.querySelector('[name=status]');
    const update = () => {
        const cancel = status.value === 'CANCELLED';
        modal.querySelector('#cancel-reason').hidden = !cancel;
        modal.querySelector('[name=reason]').required = cancel;
    };
    status.addEventListener('change', update);
    update();
}

function renderCompany(company, roles, members) {
    renderShell(`${heading('Настройки компании', company.name, actionButton('Изменить название', 'rename-company'))}
        <div class="stack"><section class="panel stack">
            <div class="row between"><h2>Сотрудники</h2><div class="row">${actionButton('Назначить роль', 'assign-role')}
                ${company.owned && roles.length ? actionButton('Пригласить сотрудника', 'invite-employee', '', 'primary') : ''}</div></div>
            <div class="table-wrap"><table aria-label="Сотрудники компании"><thead><tr><th>ФИО</th><th>Email</th><th>Роль</th><th>Действия</th></tr></thead>
            <tbody>${members.map(member => `<tr><td>${text(member.fullName)}</td><td>${text(member.email)}</td><td>${text(member.roleName)}</td><td>
            ${member.owner ? '—' : `<div class="row">${actionButton('Изменить роль', 'edit-member', `data-id="${member.id}"`)}
            ${actionButton('Убрать доступ', 'remove-member', `data-id="${member.id}"`, 'danger')}
            ${actionButton('Передать владение', 'transfer', `data-id="${member.id}"`)}</div>`}</td></tr>`).join('')}</tbody></table></div>
        </section><section class="panel stack"><div class="row between"><h2>Роли</h2>${actionButton('Новая роль', 'new-role')}</div>
            <div class="table-wrap"><table aria-label="Роли компании"><thead><tr><th>Название</th><th>Права</th><th>Действия</th></tr></thead><tbody>
            ${roles.map(role => `<tr><td>${text(role.name)}</td><td>${role.permissions.map(key => permissionNames[key]).join(', ') || 'Нет прав'}</td>
            <td><div class="row">${actionButton('Изменить', 'edit-role', `data-id="${role.id}"`)}${actionButton('Удалить роль', 'delete-role', `data-id="${role.id}"`, 'danger')}</div></td></tr>`).join('')}</tbody></table></div>
        </section></div>`);
    const path = companyPath();
    app.querySelector('[data-action=rename-company]').addEventListener('click', () => dialogForm('Название компании',
        input('Название', 'name', company.name, 'required maxlength="150"'), 'Сохранить', async data => {
            await request(path, 'PATCH', Object.fromEntries(data));
            await loadCompanies();
            await page('company');
        }));
    app.querySelector('[data-action=assign-role]').addEventListener('click', () => assignRoleForm(path, roles));
    app.querySelector('[data-action=invite-employee]')?.addEventListener('click', () => invitationForm(path, roles));
    app.querySelector('[data-action=new-role]').addEventListener('click', () => roleForm(path));
    app.querySelectorAll('[data-action=edit-role]').forEach(button => button.addEventListener('click', () =>
        roleForm(path, roles.find(role => role.id === Number(button.dataset.id)))));
    app.querySelectorAll('[data-action=delete-role]').forEach(button => button.addEventListener('click', () => {
        const role = roles.find(item => item.id === Number(button.dataset.id));
        confirmation('Удалить роль?', role.name, 'Удалить', async () => {
            await request(`${path}/roles/${role.id}`, 'DELETE');
            await page('company');
        });
    }));
    for (const button of app.querySelectorAll('[data-action=edit-member],[data-action=remove-member],[data-action=transfer]')) {
        const member = members.find(item => item.id === Number(button.dataset.id));
        button.addEventListener('click', () => {
            if (button.dataset.action === 'edit-member') assignRoleForm(path, roles, member);
            if (button.dataset.action === 'remove-member') confirmation('Убрать доступ сотрудника?', member.email, 'Убрать доступ', async () => {
                await request(`${path}/members/${member.id}`, 'DELETE');
                await page('company');
            });
            if (button.dataset.action === 'transfer') confirmation('Передать владение компанией?',
                `${member.fullName} станет владельцем. Предыдущий владелец потеряет доступ к компании.`, 'Передать владение', async () => {
                    await request(`${path}/transfer`, 'POST', {accountId: member.id});
                    await loadCompanies();
                    await page('orders');
                });
        });
    }
}

function renderCompanies(archived) {
    const listed = state.profile.globalAdmin || !state.ownerAccount
        ? state.companies : state.companies.filter(company => company.owned);
    const testActions = company => {
        if (!state.profile.globalAdmin) return '';
        const attrs = `data-id="${company.id}"`;
        return actionButton(company.testCompany ? 'Снять тестовую отметку' : 'Пометить тестовой', 'company-test-mark', attrs)
            + (company.testCompany ? actionButton('Удалить безвозвратно', 'company-test-purge', attrs, 'danger') : '');
    };
    const testLabel = company => company.testCompany ? '<span class="pill">Тестовая</span>' : '';
    renderShell(`${heading('Кабинет', 'Компании', state.canCreateCompany ? actionButton('Создать компанию', 'new-company', '', 'primary') : '')}
        <section class="panel stack">${listed.length ? listed.map(company => `<div class="row between">
            <div><h2>${text(company.name)} ${company.id === state.companyId ? '<span class="pill">Текущая</span>' : ''} ${testLabel(company)}</h2>
            <p class="muted">БИК / SWIFT: ${text(company.bic || '—')}</p></div><div class="row">
            ${actionButton('Открыть', 'select-company', `data-id="${company.id}"`)}
            ${company.manages ? actionButton('Изменить БИК', 'company-bic', `data-id="${company.id}"`) : ''}
            ${company.owned ? actionButton('Архивировать', 'archive-company', `data-id="${company.id}"`, 'danger') : ''}
            ${testActions(company)}</div></div>`).join('')
            : '<p class="empty">Доступных компаний пока нет.</p>'}</section>
        ${archived.length ? `<section class="panel stack"><h2>Архив компаний</h2>${archived.map(company => `<div class="row between">
            <span>${text(company.name)} · БИК / SWIFT: ${text(company.bic || '—')} ${testLabel(company)}</span>
            <div class="row">${actionButton('Восстановить', 'restore-company', `data-id="${company.id}"`)}${testActions(company)}</div></div>`).join('')}</section>` : ''}`);
    for (const button of app.querySelectorAll('[data-action=company-test-mark], [data-action=company-test-purge]')) {
        const company = [...listed, ...archived].find(item => item.id === Number(button.dataset.id));
        const path = `/api/companies/${company.id}`;
        if (button.dataset.action === 'company-test-mark') {
            button.addEventListener('click', () => confirmation(company.testCompany ? 'Снять тестовую отметку?' : 'Пометить компанию тестовой?',
                `${company.name} (#${company.id}). ${company.testCompany ? 'Удаление станет недоступно.' : 'Используйте эту отметку только для тестовых данных.'}`,
                company.testCompany ? 'Снять отметку' : 'Пометить тестовой', async () => {
                    await request(`${path}/test-classification`, 'PUT', {testCompany: !company.testCompany});
                    await page('companies');
                }));
        } else {
            button.addEventListener('click', () => dialogForm('Удалить тестовую компанию безвозвратно?',
                `<p class="wide">Компания «${text(company.name)}» (#${company.id}), её заказы, рейсы, оплаты и документы будут удалены без возможности восстановления в приложении. Аккаунты пользователей сохранятся.</p>`
                + input('Введите точное название компании', 'name', '', 'required maxlength="150" autocomplete="off"'),
                'Удалить безвозвратно', async data => {
                    await request(`${path}/purge-test`, 'POST', {name: data.get('name')});
                    await page('companies');
                    showNotice('Тестовая компания удалена');
                }, true));
        }
    }
}

function renderDirectory(company, entries) {
    const editable = company.permissions.includes('ORDERS_EDIT');
    renderShell(`${heading(company.name, 'Справочники')}<div class="stack">${[['CLIENT', 'Заказчики'], ['CARRIER', 'Перевозчики']]
        .map(([kind, title]) => `<section class="panel stack"><div class="row between"><h2>${title}</h2>
            ${editable ? actionButton('Добавить', 'new-party', `data-kind="${kind}"`, 'primary') : ''}</div>
            <label>Поиск по названию или ИИН/БИН/ИНН<input type="search" data-filter="${kind}"></label>
            <div class="table-wrap"><table><thead><tr><th>Название</th><th>ИИН/БИН/ИНН</th><th>Телефон</th>${editable ? '<th>Действия</th>' : ''}</tr></thead>
            <tbody data-entries="${kind}"></tbody></table></div></section>`).join('')}</div>`);
    const path = companyPath();
    const edit = (kind, entry) => dialogForm(entry ? 'Изменить контрагента' : 'Добавить контрагента',
        input('Полное название', 'legalName', entry?.legalName, 'required maxlength="150"')
        + input('ИИН/БИН/ИНН', 'taxId', entry?.taxId, 'required inputmode="numeric" pattern="[0-9]{10,12}" maxlength="12"')
        + input('Телефон', 'phone', entry?.phone, 'type="tel" maxlength="40"'), 'Сохранить', async data => {
            await request(`${path}/directory${entry ? `/${entry.id}` : ''}`, entry ? 'PUT' : 'POST', {kind, ...Object.fromEntries(data)});
            await page('directory');
        });
    for (const search of app.querySelectorAll('[data-filter]')) {
        const kind = search.dataset.filter;
        const body = app.querySelector(`[data-entries=${kind}]`);
        const render = () => {
            const query = search.value.trim().toLocaleLowerCase('ru');
            body.innerHTML = entries.filter(entry => entry.kind === kind && (entry.legalName.toLocaleLowerCase('ru').includes(query) || entry.taxId.includes(query)))
                .map(entry => `<tr><td>${text(entry.legalName)}</td><td>${text(entry.taxId)}</td><td>${text(entry.phone || '—')}</td>
                ${editable ? `<td>${actionButton('Изменить', 'edit-party', `data-id="${entry.id}"`)}</td>` : ''}</tr>`).join('')
                || `<tr><td colspan="${editable ? 4 : 3}" class="muted">Записей нет</td></tr>`;
            body.querySelectorAll('[data-action=edit-party]').forEach(button => button.addEventListener('click', () =>
                edit(kind, entries.find(entry => entry.id === Number(button.dataset.id)))));
        };
        search.addEventListener('input', render);
        render();
    }
    app.querySelectorAll('[data-action=new-party]').forEach(button => button.addEventListener('click', () => edit(button.dataset.kind)));
}

function assignRoleForm(path, roles, member, afterSave = () => page('company')) {
    dialogForm(member ? 'Изменить роль сотрудника' : 'Назначить роль',
        `<p class="wide muted small">Введите email уже зарегистрированного сотрудника.</p>`
        + input('Email', 'email', member?.email, `type="email" required maxlength="190" ${member ? 'readonly' : ''}`)
        + `<label>Роль<select name="roleId" required>${roles.map(role => `<option value="${role.id}" ${role.id === member?.roleId ? 'selected' : ''}>${text(role.name)}</option>`).join('')}</select></label>`,
        'Назначить', async data => {
            await request(`${path}/members`, 'PUT', {email: data.get('email'), roleId: Number(data.get('roleId'))});
            await afterSave();
        });
}

function roleForm(path, role) {
    dialogForm(role ? 'Изменить роль' : 'Новая роль', input('Название', 'name', role?.name, 'required maxlength="80"')
        + `<div class="wide stack">${Object.entries(permissionNames).map(([key, name]) =>
            `<label class="row"><input type="checkbox" name="permissions" value="${key}" ${role?.permissions.includes(key) ? 'checked' : ''}>${name}</label>`).join('')}</div>`,
        'Сохранить роль', async data => {
            await request(`${path}/roles${role ? `/${role.id}` : ''}`, role ? 'PUT' : 'POST',
                {name: data.get('name'), permissions: data.getAll('permissions')});
            await page('company');
        });
}

function renderProfile() {
    renderShell(`${heading('Аккаунт', 'Мой профиль')}<div class="panel stack"><h2>${text(state.profile.fullName)}</h2>
        <p class="muted">${text(state.profile.email)}</p><div class="row">${actionButton('Изменить ФИО', 'edit-profile')}
        ${actionButton('Изменить пароль', 'change-password')}
        ${state.profile.globalAdmin ? actionButton('Изменить email', 'change-email') : actionButton('Удалить профиль', 'delete-profile', '', 'danger')}</div></div>`);
}

function renderAdmin(users) {
    const actions = `<div class="row">${actionButton('Выдать приглашение', 'issue-invitation')}
        ${actionButton('Создать администратора', 'create-administrator', '', 'primary')}</div>`;
    renderShell(`${heading('Администрирование', 'Пользователи', actions)}
        <section class="panel stack"><h2>Аккаунты</h2><div class="table-wrap"><table aria-label="Аккаунты"><thead><tr>
        <th>ФИО</th><th>Email</th><th>Состояние</th><th>Действия</th></tr></thead><tbody>
        ${users.map(user => `<tr><td><button class="text-button" data-action="admin-profile" data-id="${user.id}">${text(user.fullName)}</button></td><td>${text(user.email)}</td><td>${user.globalAdmin ? 'Администратор' : user.active ? 'Активен' : 'Удалён'}</td>
            <td>${user.active && user.id !== state.profile.id ? `<div class="row">${actionButton('Сбросить пароль', 'reset-account', `data-id="${user.id}"`)}
            ${user.globalAdmin ? '' : actionButton('Удалить профиль', 'delete-account', `data-id="${user.id}"`, 'danger')}</div>` : '—'}</td></tr>`).join('')}
        </tbody></table></div></section>`);
    for (const button of app.querySelectorAll('[data-action=reset-account],[data-action=delete-account]')) {
        const user = users.find(account => account.id === Number(button.dataset.id));
        button.addEventListener('click', () => {
            if (button.dataset.action === 'reset-account') {
                confirmation('Сбросить пароль?', `Текущий пароль для ${user.email} перестанет действовать.`, 'Сбросить пароль', async () => {
                    const result = await request(`/api/admin/accounts/${user.id}/reset-password`, 'POST');
                    showTemporaryPassword(result.temporaryPassword, user.email);
                });
            } else {
                confirmation('Удалить профиль?', user.email, 'Удалить профиль', async () => {
                    await request(`/api/admin/accounts/${user.id}`, 'DELETE');
                    await page('admin');
                });
            }
        });
    }
}

function showPrivateResult(title, details) {
    modal.close();
    setTimeout(() => {
        modal.innerHTML = `<div class="row between"><h2 id="modal-title">${text(title)}</h2>${actionButton('Закрыть', 'close-modal')}</div>
            <div class="stack">${details}</div>`;
        modal.showModal();
    }, 0);
}

function showTemporaryPassword(password, email) {
    showPrivateResult('Временный пароль', `<p>Передайте пароль пользователю ${text(email)}. При первом входе его нужно будет заменить.</p>
        ${input('Пароль', 'temporaryPassword', password, 'readonly autocomplete="off"')}`);
}

function invitationForm(companyPath, roles) {
    dialogForm(companyPath ? 'Пригласить сотрудника' : 'Выдать приглашение',
        input('Email', 'email', '', 'type="email" required maxlength="190"')
        + (companyPath ? `<label>Роль<select name="roleId">${roles.map(role => `<option value="${role.id}">${text(role.name)}</option>`).join('')}</select></label>`
            : '<label>Тип аккаунта<select name="type"><option value="EMPLOYEE">Сотрудник</option><option value="OWNER">Владелец компании</option></select></label>'),
        'Сформировать код', async data => {
            const result = await request(companyPath ? `${companyPath}/invitations` : '/api/admin/invitations', 'POST', Object.fromEntries(data));
            const expiry = new Date(result.expiresAt).toLocaleString('ru-KZ', {dateStyle: 'medium', timeStyle: 'short'});
            const type = result.type === 'OWNER' ? 'Владелец компании' : 'Сотрудник';
            showPrivateResult('Приглашение создано', `<p>${text(result.email)} · ${type}</p>
                <p>Передайте получателю код и адрес сайта. Код действует до ${text(expiry)} по вашему местному времени.</p>
                ${input('Код приглашения', 'code', result.code, 'readonly autocomplete="off"')}`);
        });
}

function administratorForm() {
    dialogForm('Создать администратора',
        input('ФИО', 'fullName', '', 'required maxlength="150"')
        + input('Email', 'email', '', 'type="email" required maxlength="190"')
        + '<p class="wide muted small">Системный администратор получит доступ ко всем компаниям и профилям.</p>',
        'Создать', async data => {
            const result = await request('/api/admin/accounts', 'POST', Object.fromEntries(data));
            await page('admin');
            showTemporaryPassword(result.temporaryPassword, result.profile.email);
        });
}

function renderAdminProfile({profile, assignments, companyLimit}) {
    renderShell(`${heading('Профили', profile.fullName, actionButton('Все профили', 'admin'))}
        <section class="panel stack"><p>${text(profile.email)}</p><h2>Компании и роли</h2>
        ${profile.globalAdmin ? '<p>Системный администратор имеет доступ ко всем компаниям.</p>' : ''}
        ${profile.active && !profile.globalAdmin ? `<p>Лимит компаний: ${companyLimit}</p>${actionButton('Изменить лимит компаний', 'owner-limit')}` : ''}
        ${!profile.active ? actionButton('Восстановить профиль', 'restore-profile') : ''}
        ${assignments.map(entry => `<div class="row between"><span>${text(entry.companyName)} · ${text(entry.roleName)}</span>
            ${!entry.owner && profile.active ? actionButton('Изменить роль', 'admin-edit-role', `data-id="${entry.companyId}"`) : ''}</div>`).join('')}
        ${profile.active && !profile.globalAdmin ? `<label>Компания для назначения<select id="profile-company">
            ${state.companies.filter(company => !assignments.some(entry => entry.owner && entry.companyId === company.id)).map(company => `<option value="${company.id}">${text(company.name)}</option>`).join('')}
            </select></label>${actionButton('Назначить роль', 'admin-assign-role')}` : ''}</section>`);
    app.querySelector('[data-action=owner-limit]')?.addEventListener('click', () => dialogForm('Лимит компаний',
        input('Максимум действующих компаний', 'limit', companyLimit, 'type="number" min="0" max="2147483647" required'), 'Сохранить', async data => {
            await request(`/api/admin/accounts/${profile.id}/company-limit`, 'PUT', {limit: Number(data.get('limit'))});
            await page('admin-profile', profile.id);
        }));
    app.querySelector('[data-action=restore-profile]')?.addEventListener('click', () => confirmation('Восстановить профиль?', profile.email, 'Восстановить', async () => {
        await request(`/api/admin/accounts/${profile.id}/restore`, 'POST');
        await page('admin-profile', profile.id);
    }));
    const edit = async companyId => {
        if (!companyId) return showNotice('Нет доступных компаний');
        const path = `/api/companies/${companyId}`;
        try {
            const roles = await request(`${path}/roles`);
            if (!roles.length) return showNotice('Сначала создайте роль в этой компании');
            const current = assignments.find(entry => entry.companyId === companyId);
            assignRoleForm(path, roles, {...profile, roleId: current?.roleId}, () => page('admin-profile', profile.id));
        } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
    };
    app.querySelectorAll('[data-action=admin-edit-role]').forEach(button => button.addEventListener('click', () => void edit(Number(button.dataset.id))));
    app.querySelector('[data-action=admin-assign-role]')?.addEventListener('click', () => void edit(Number(app.querySelector('#profile-company').value)));
}

document.addEventListener('click', async event => {
    const button = event.target.closest('[data-action]');
    if (!button) return;
    try {
        switch (button.dataset.action) {
            case 'close-modal': modal.close(); break;
            case 'register': renderAuth(true); break;
            case 'login': renderAuth(); break;
            case 'logout':
                try { await request('/api/auth/logout', 'POST'); }
                catch (error) { if (error.status !== 401) throw error; }
                forgetSession();
                break;
            case 'orders': case 'companies': case 'company': case 'directory': case 'finance-register': case 'profile': case 'admin': case 'notifications': await page(button.dataset.action); break;
            case 'send-notification': notificationForm(); break;
            case 'admin-profile': await page('admin-profile', Number(button.dataset.id)); break;
            case 'issue-invitation': invitationForm(); break;
            case 'create-administrator': administratorForm(); break;
            case 'select-company':
                state.companyId = Number(button.dataset.id);
                sessionStorage.setItem('logistic.company', button.dataset.id);
                await page('orders');
                break;
            case 'new-company':
                dialogForm('Новая компания', input('Название', 'name', '', 'required maxlength="150"')
                    + (state.profile.globalAdmin ? input('Email владельца', 'ownerEmail', '', 'type="email" required maxlength="190"') : ''),
                    'Создать', async data => {
                        await request('/api/companies', 'POST', Object.fromEntries(data));
                        await page('companies');
                    });
                break;
            case 'archive-company': {
                const company = state.companies.find(item => item.id === Number(button.dataset.id));
                confirmation('Архивировать компанию?', `${company.name}. Заказы и история сохранятся в базе.`, 'Архивировать', async () => {
                    await request(`/api/companies/${company.id}`, 'DELETE');
                    await page('companies');
                });
                break;
            }
            case 'restore-company':
                await request(`/api/companies/${button.dataset.id}/restore`, 'POST');
                await page('companies');
                break;
            case 'company-bic': {
                const company = state.companies.find(item => item.id === Number(button.dataset.id));
                dialogForm('БИК / SWIFT компании', input('БИК / SWIFT', 'bic', company.bic, 'maxlength="11"'), 'Сохранить', async data => {
                    await request(`/api/companies/${company.id}/bic`, 'PUT', {bic: data.get('bic').trim().toUpperCase()});
                    await page('companies');
                });
                break;
            }
            case 'open-order': await page('detail', Number(button.dataset.id)); break;
            case 'new-order': await loadForm('CLIENT', entries => orderForm(null, entries)); break;
            case 'change-password': dialogForm('Изменить пароль', passwordFields(), 'Сохранить пароль', savePassword); break;
            case 'change-email':
                dialogForm('Изменить email',
                    input('Новый email', 'email', '', 'type="email" required maxlength="190" autocomplete="username"')
                    + input('Текущий пароль', 'password', '', 'type="password" required maxlength="72" autocomplete="current-password"'),
                    'Сохранить', async data => {
                        await request('/api/account/email', 'POST', Object.fromEntries(data));
                        forgetSession();
                        showNotice('Email изменён. Войдите с новым адресом.');
                    });
                break;
            case 'edit-profile':
                dialogForm('Изменить ФИО', input('ФИО', 'fullName', state.profile.fullName, 'required maxlength="150"'), 'Сохранить', async data => {
                    await request('/api/account', 'PATCH', Object.fromEntries(data));
                    state.profile = await request('/api/account');
                    renderProfile();
                });
                break;
            case 'delete-profile':
                confirmation('Удалить профиль?', 'Вы потеряете доступ ко всем компаниям.', 'Удалить профиль', async () => {
                    await request('/api/account', 'DELETE');
                    forgetSession();
                });
                break;
        }
    } catch (error) {
        if (!showSessionError(error)) showNotice(error.message);
    }
});

modal.addEventListener('close', () => { if (!modal.open) modal.replaceChildren(); });

for (const event of ['pointerdown', 'keydown']) {
    document.addEventListener(event, () => { lastInteraction = Date.now(); });
}
window.addEventListener('focus', () => {
    lastInteraction = Date.now();
    void refreshUnread();
});
setInterval(() => {
    if (Date.now() - lastInteraction < 60_000) void refreshUnread();
}, 20_000);

loadSession().catch(error => {
    renderAuth();
    if (error.status !== 401) showNotice(error.message);
});
