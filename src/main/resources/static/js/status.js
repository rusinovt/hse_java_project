import { modal, statuses, companyPath, request, showNotice, input } from './core.js';
import { page } from './navigation.js';
import { dialogForm } from './forms.js';

export function statusForm(order, choices) {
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
