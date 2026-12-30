import { app, state, runtime, selectedCompany, request, showNotice, forgetSession, brand, input, actionButton, bindForm, errorBox } from './core.js';
import { page } from './navigation.js';
import { refreshUnread } from './notifications.js';

export function renderAuth(register = false) {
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
        runtime.csrf = undefined;
        await loadSession();
    });
}

export async function loadCompanies() {
    [state.companies, state.canCreateCompany, state.ownerAccount] = await Promise.all([
        request('/api/companies'), request('/api/companies/can-create'), request('/api/companies/owner-account')
    ]);
    if (!selectedCompany()) state.companyId = state.companies[0]?.id ?? null;
}

export async function loadSession() {
    state.profile = await request('/api/account');
    if (state.profile.mustChangePassword) {
        renderPasswordChange();
        return;
    }
    await loadCompanies();
    await page('orders');
    void refreshUnread();
}

export function passwordFields() {
    return input('Текущий пароль', 'oldPassword', '', 'type="password" required maxlength="72" autocomplete="current-password"')
        + input('Новый пароль', 'newPassword', '', 'type="password" required minlength="12" maxlength="72" autocomplete="new-password"');
}

export async function savePassword(data) {
    await request('/api/account/password', 'POST', Object.fromEntries(data));
    forgetSession();
    showNotice('Пароль изменён. Войдите снова.');
}

export function renderPasswordChange() {
    app.removeAttribute('aria-busy');
    app.innerHTML = `<div class="auth-main"><form class="auth-form stack">
        ${brand()}<h2>Замените временный пароль</h2>${passwordFields()}${errorBox}
        <button type="submit" class="btn primary">Сохранить пароль</button>${actionButton('Выйти', 'logout')}
        </form></div>`;
    bindForm(app.querySelector('form'), savePassword);
}
