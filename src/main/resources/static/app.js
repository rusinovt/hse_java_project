import { modal, state, runtime, request, showNotice, showSessionError, forgetSession, input } from './js/core.js';
import { renderAuth, loadSession, passwordFields, savePassword } from './js/auth.js';
import { page } from './js/navigation.js';
import { refreshUnread, notificationForm } from './js/notifications.js';
import { dialogForm, confirmation, loadForm } from './js/forms.js';
import { orderForm } from './js/orderForm.js';
import { invitationForm, administratorForm } from './js/profiles.js';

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
                    await page('profile');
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
    document.addEventListener(event, () => { runtime.lastInteraction = Date.now(); });
}
window.addEventListener('focus', () => {
    runtime.lastInteraction = Date.now();
    void refreshUnread();
});
setInterval(() => {
    if (Date.now() - runtime.lastInteraction < 60_000) void refreshUnread();
}, 20_000);

loadSession().catch(error => {
    renderAuth();
    if (error.status !== 401) showNotice(error.message);
});
