import { permissionNames, text, request, input } from './core.js';
import { page } from './navigation.js';
import { dialogForm } from './forms.js';

export function assignRoleForm(path, roles, member, afterSave = () => page('company')) {
    dialogForm(member ? 'Изменить роль сотрудника' : 'Назначить роль',
        `<p class="wide muted small">Введите email уже зарегистрированного сотрудника.</p>`
        + input('Email', 'email', member?.email, `type="email" required maxlength="190" ${member ? 'readonly' : ''}`)
        + `<label>Роль<select name="roleId" required>${roles.map(role => `<option value="${role.id}" ${role.id === member?.roleId ? 'selected' : ''}>${text(role.name)}</option>`).join('')}</select></label>`,
        'Назначить', async data => {
            await request(`${path}/members`, 'PUT', {email: data.get('email'), roleId: Number(data.get('roleId'))});
            await afterSave();
        });
}

export function roleForm(path, role) {
    dialogForm(role ? 'Изменить роль' : 'Новая роль', input('Название', 'name', role?.name, 'required maxlength="80"')
        + `<div class="wide stack">${Object.entries(permissionNames).map(([key, name]) =>
            `<label class="row"><input type="checkbox" name="permissions" value="${key}" ${role?.permissions.includes(key) ? 'checked' : ''}>${name}</label>`).join('')}</div>`,
        'Сохранить роль', async data => {
            await request(`${path}/roles${role ? `/${role.id}` : ''}`, role ? 'PUT' : 'POST',
                {name: data.get('name'), permissions: data.getAll('permissions')});
            await page('company');
        });
}
