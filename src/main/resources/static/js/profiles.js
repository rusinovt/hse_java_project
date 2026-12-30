import { app, modal, state, text, companyPath, request, showNotice, showSessionError, input, actionButton } from './core.js';
import { renderShell, heading, page } from './navigation.js';
import { dialogForm, confirmation } from './forms.js';
import { assignRoleForm } from './roles.js';

export function renderProfile(assignments) {
    const companies = assignments.length
        ? `<div class="table-wrap"><table aria-label="Компании и роли">
            <thead><tr><th>Компания</th><th>Роль</th></tr></thead>
            <tbody>${assignments.map(item => `<tr><td>${text(item.companyName)}</td>
                <td>${text(item.roleName)}</td></tr>`).join('')}</tbody>
        </table></div>`
        : '<p class="muted">У вас пока нет назначений в компаниях.</p>';
    renderShell(`${heading('Аккаунт', 'Мой профиль')}<div class="panel stack"><h2>${text(state.profile.fullName)}</h2>
        <p class="muted">${text(state.profile.email)}</p><div class="row">${actionButton('Изменить ФИО', 'edit-profile')}
        ${actionButton('Изменить пароль', 'change-password')}
        ${state.profile.globalAdmin ? actionButton('Изменить email', 'change-email') : actionButton('Удалить профиль', 'delete-profile', '', 'danger')}</div></div>
        <section class="panel stack"><h2>Компании и роли</h2>${companies}</section>`);
}

export function renderAdmin(users) {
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

export function showPrivateResult(title, details) {
    modal.close();
    setTimeout(() => {
        modal.innerHTML = `<div class="row between"><h2 id="modal-title">${text(title)}</h2>${actionButton('Закрыть', 'close-modal')}</div>
            <div class="stack">${details}</div>`;
        modal.showModal();
    }, 0);
}

export function showTemporaryPassword(password, email) {
    showPrivateResult('Временный пароль', `<p>Передайте пароль пользователю ${text(email)}. При первом входе его нужно будет заменить.</p>
        ${input('Пароль', 'temporaryPassword', password, 'readonly autocomplete="off"')}`);
}

export function invitationForm(companyPath, roles) {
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

export function administratorForm() {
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

export function renderAdminProfile({profile, assignments, companyLimit}) {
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
