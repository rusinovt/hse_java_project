// Пустая необязательная дата передаётся на сервер как null.
export function isoDate(value) {
    if (!value) return null;

    const parts = /^(\d{2})\.(\d{2})\.(\d{4})$/.exec(value);
    if (!parts) throw new Error('Введите дату в формате ДД.ММ.ГГГГ');

    const [, day, month, year] = parts;
    const iso = `${year}-${month}-${day}`;
    const parsed = new Date(`${iso}T00:00:00Z`);
    if (!Number.isFinite(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== iso) {
        throw new Error('Укажите существующую календарную дату');
    }

    return iso;
}
