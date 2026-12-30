import { app, modal, state, runtime, text, request, showNotice, input, actionButton } from './core.js';
import { renderShell, heading } from './navigation.js';
import { dialogForm } from './forms.js';

export function updateNotificationDot() {
    const button = app.querySelector('[data-action=notifications]');
    if (!button) return;
    button.querySelector('.notification-dot').hidden = !state.unread;
    button.setAttribute('aria-label', state.unread ? 'Уведомления, есть непрочитанные' : 'Уведомления');
}

export async function refreshUnread() {
    if (!state.profile || state.profile.mustChangePassword || document.hidden) return;
    const check = ++runtime.unreadCheck;
    try {
        const unread = await request('/api/notifications/unread');
        if (check === runtime.unreadCheck) {
            state.unread = unread;
            updateNotificationDot();
        }
    } catch {
    }
}

export function renderNotifications(items) {
    renderShell(`${heading('Кабинет', 'Уведомления', state.profile.globalAdmin
        ? actionButton('Отправить уведомление', 'send-notification', '', 'primary') : '')}
        <div class="stack">${items.length ? items.map(item => `<article class="panel stack">
            <div class="row between"><h2 class="notification-message">${text(item.title)}</h2>
                <time class="muted small" datetime="${text(item.createdAt)}">${text(new Date(item.createdAt).toLocaleString('ru-KZ'))}</time></div>
            <p class="notification-message">${text(item.message)}</p></article>`).join('')
            : '<p class="panel empty">Уведомлений пока нет.</p>'}</div>`);
}

export function notificationForm() {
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
