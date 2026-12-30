import { modal, runtime, text, companyPath, request, showNotice, showSessionError, input, actionButton } from './core.js';
import { dialogForm } from './forms.js';

export async function delegationsForm(order) {
    const path = `${companyPath()}/orders/${order.id}/delegations`;
    const version = runtime.navigation;
    try {
        const entries = await request(path);
        if (version !== runtime.navigation || modal.open) return;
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
