import { renderAuth } from './auth.js';
import { page } from './navigation.js';

'use strict';

export const app = document.querySelector('#app');
export const modal = document.querySelector('#modal');
export const notice = document.querySelector('#notice');
export const statuses = {
    NEW: 'Новый', CONFIRMED: 'Подтверждён', READY: 'Готов к рейсу', IN_TRANSIT: 'В пути',
    DELIVERED: 'Доставлен', CLOSED: 'Закрыт', CANCELLED: 'Отменён'
};
export const permissionNames = {ORDERS_READ: 'Просмотр заказов', ORDERS_EDIT: 'Работа с заказами и рейсами', ORDERS_ALL: 'Все заказы компании', FINANCE: 'Финансы', APPROVE_REPLACEMENT: 'Подтверждение аннулирования выпущенного заказа'};
export const state = {profile: null, companies: [], companyId: Number(sessionStorage.getItem('logistic.company')) || null, page: 'orders', selected: null, unread: false};
export const runtime = { navigation: 0, unreadCheck: 0, lastInteraction: Date.now() };

export const text = value => String(value ?? '').replace(/[&<>"']/g, char => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
})[char]);
export const tag = status => `<span class="pill ${text(status)}">${text(statuses[status] ?? status)}</span>`;
export const formatNumber = new Intl.NumberFormat('ru-KZ', {maximumFractionDigits: 2});
export const currencies = {KZT: 'Тенге (KZT)', RUB: 'Рубли (RUB)', EUR: 'Евро (EUR)', USD: 'Доллары США (USD)'};
export const currencySigns = {KZT: '₸', RUB: '₽', EUR: '€', USD: '$'};
export const money = (value, currency) => value == null ? '—' : `${formatNumber.format(value)} ${currencySigns[currency] ?? currencySigns.KZT}`;
export const date = value => value ? value.split('-').reverse().join('.') : '—';
export const transportType = domestic => domestic == null ? 'Не указан' : domestic ? 'Внутренняя' : 'Международная';
export const labelOrder = id => `ЗК-${String(id).padStart(5, '0')}`;
export const selectedCompany = () => state.companies.find(company => company.id === state.companyId);
export const companyPath = () => `/api/companies/${state.companyId}`;
export const hasFinanceRegister = company => ['ORDERS_READ', 'ORDERS_ALL', 'FINANCE'].every(key => company?.permissions.includes(key));

export async function request(path, method = 'GET', body) {
    const headers = {Accept: 'application/json'};
    if (method !== 'GET') {
        if (!runtime.csrf) runtime.csrf = await request('/api/auth/csrf');
        headers[runtime.csrf.header] = runtime.csrf.token;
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

export function downloadFile(file, name) {
    const url = URL.createObjectURL(file);
    const link = document.createElement('a');
    link.href = url;
    link.download = name;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
}

export function showNotice(message) {
    notice.textContent = message;
    clearTimeout(runtime.noticeTimer);
    runtime.noticeTimer = setTimeout(() => { notice.textContent = ''; }, 4500);
}

export function showSessionError(error) {
    if (error.status === 401 && state.profile) {
        forgetSession();
        showNotice('Сеанс завершён. Войдите снова.');
        return true;
    }
    return false;
}

export function forgetSession() {
    sessionStorage.removeItem('logistic.session');
    sessionStorage.removeItem('logistic.company');
    runtime.navigation++;
    runtime.unreadCheck++;
    if (modal.open) modal.close();
    Object.assign(state, {profile: null, companies: [], companyId: null, page: 'orders', selected: null, unread: false});
    runtime.csrf = undefined;
    renderAuth();
}

export function brand() {
    return '<div class="brand"><span class="brand-mark" aria-hidden="true">LO</span>Logistic Only</div>';
}

export function input(label, name, value = '', attributes = '') {
    return `<label>${label}<input name="${name}" value="${text(value)}" ${attributes}></label>`;
}

export function actionButton(label, action, attrs = '', style = '') {
    return `<button type="button" class="btn ${style}" data-action="${action}" ${attrs}>${label}</button>`;
}

export function bindForm(form, submit) {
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

export const errorBox = '<p class="form-error wide" role="alert"></p>';
