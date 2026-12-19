// Photos ("Fotos"): the owner uploads color photos from the phone or desktop, the server makes the grayscale picture
// for the Kindle. One file per request (raw body), one after the other. Per photo: caption, date, album, tags,
// persons, enabled and the focal point (tap on the picture). User text is only ever set as text, never as HTML.
// No secure-context APIs (plain HTTP on the LAN).
import {api, apiBinary, apiUpload} from './api.js';
import {t} from './i18n.js';
import {el, errorText} from './views.js';
import {personBadge} from './persons.js';
import {setLeaveGuard} from './sections.js';
import {focalFromTap, hasPerson, looksLikeImage, parseTags, photoPersons, previewPath, retryableUpload, tooLarge,
  uploadErrorKey} from './photos-model.js';

const BASE = '/admin/photo';

/** Uploads one file; while the server is busy with another photo, waits as told (Retry-After) and tries again. */
async function uploadWithRetry(file) {
  for (let attempt = 1; ; attempt++) {
    try {
      return await apiUpload(BASE + '/photos', file);
    } catch (error) {
      if (!retryableUpload(error, attempt)) {
        throw error;
      }
      const seconds = Math.min(10, Math.max(1, Number.parseInt(error.retryAfter, 10) || 2));
      await new Promise((resolve) => setTimeout(resolve, seconds * 1000));
    }
  }
}

function uploadError(error, name) {
  const key = uploadErrorKey(error.code);
  const reason = key ? t(key) : errorText(error);
  return t('photos.upload.failed', {name, reason});
}

/** The photo section. */
export async function renderPhotos(root) {
  root.replaceChildren(el('p', {text: t('photos.loading')}));
  let photos;
  let persons;
  let targets;
  let settings;
  try {
    [photos, persons, targets, settings] = await Promise.all([api('GET', BASE + '/photos'),
      api('GET', '/admin/persons'), api('GET', '/admin/targets'), api('GET', BASE + '/settings')]);
  } catch (error) {
    root.replaceChildren(el('p', {class: 'error-text', role: 'alert', text: errorText(error)}));
    return;
  }
  let editing = null;
  setLeaveGuard(() => editing !== null && editing.dirty());
  const status = el('p', {class: 'hint', role: 'status', 'aria-live': 'polite'});
  const errors = el('ul', {class: 'photo-errors error-text', role: 'alert'});
  const list = el('div', {class: 'photo-list'});

  const reload = async () => {
    photos = await api('GET', BASE + '/photos');
    drawList();
  };

  async function uploadFiles(files) {
    const chosen = Array.from(files || []);
    if (!chosen.length) {
      return;
    }
    errors.replaceChildren();
    let done = 0;
    for (const file of chosen) {
      status.textContent = t('photos.upload.progress', {current: done + 1, total: chosen.length, name: file.name});
      if (!looksLikeImage(file)) {
        errors.append(el('li', {text: t('photos.upload.failed', {name: file.name,
          reason: t('photos.upload.unsupported_format')})}));
        done++;
        continue;
      }
      if (tooLarge(file, settings.maxUploadMb)) {
        errors.append(el('li', {text: t('photos.upload.failed', {name: file.name,
          reason: t('photos.upload.too_large')})}));
        done++;
        continue;
      }
      try {
        await uploadWithRetry(file);
      } catch (error) {
        errors.append(el('li', {text: uploadError(error, file.name)}));
      }
      done++;
    }
    const failed = errors.children.length;
    status.textContent = t('photos.upload.done', {count: chosen.length - failed});
    try {
      await reload();
    } catch (error) {
      errors.append(el('li', {text: errorText(error)}));
    }
  }

  const fileInput = el('input', {type: 'file', accept: 'image/jpeg', multiple: true, id: 'photo-files',
    class: 'visually-hidden', onchange: (event) => {
      uploadFiles(event.target.files).finally(() => {
        event.target.value = '';
      });
    }});
  const drop = el('div', {class: 'card photo-drop'},
    el('h3', {text: t('photos.upload.title')}),
    el('p', {class: 'hint', text: t('photos.upload.hint', {mb: settings.maxUploadMb})}),
    fileInput,
    el('label', {for: 'photo-files', class: 'button-like', text: t('photos.upload.choose')}),
    el('p', {class: 'hint photo-drop-text', text: t('photos.upload.drop')}),
    status, errors);
  drop.addEventListener('dragover', (event) => {
    event.preventDefault();
    drop.classList.add('dragging');
  });
  drop.addEventListener('dragleave', () => drop.classList.remove('dragging'));
  drop.addEventListener('drop', (event) => {
    event.preventDefault();
    drop.classList.remove('dragging');
    uploadFiles(event.dataTransfer ? event.dataTransfer.files : []);
  });

  function drawList() {
    if (!photos.length) {
      list.replaceChildren(el('p', {class: 'empty', text: t('photos.empty')}));
      return;
    }
    list.replaceChildren(...photos.map((photo) => photoCard(photo)));
  }

  function photoCard(photo) {
    const card = el('article', {class: 'card photo-card' + (photo.enabled ? '' : ' photo-disabled')});
    const meta = el('div', {class: 'photo-meta'},
      el('strong', {text: photo.caption || t('photos.noCaption')}),
      el('span', {class: 'hint', text: [photo.takenOn || '', photo.album || '', ...(photo.tags || []).map((tag) => '#' + tag)]
        .filter(Boolean).join(' · ')}),
      el('span', {class: 'photo-persons'}, ...photoPersons(photo, persons)
        .map((person) => el('span', {class: 'photo-person'}, personBadge(person), el('span', {text: person.name})))),
      photo.enabled ? null : el('span', {class: 'hint', text: t('photos.disabled')}));
    const actions = el('div', {class: 'actions'},
      el('button', {type: 'button', class: 'link', text: t('common.edit'), onclick: () => edit(card, photo)}));
    card.append(el('img', {class: 'photo-thumb', src: photo.thumbUrl, alt: photo.caption || t('photos.noCaption'),
      loading: 'lazy', width: 160}), meta, actions);
    return card;
  }

  function edit(card, photo) {
    if (editing) {
      editing.close();
    }
    let focal = {x: photo.focal.x, y: photo.focal.y};
    const marker = el('span', {class: 'photo-focal-marker', 'aria-hidden': 'true'});
    const placeMarker = () => {
      marker.style.left = (focal.x * 100) + '%';
      marker.style.top = (focal.y * 100) + '%';
    };
    placeMarker();
    const image = el('img', {src: photo.thumbUrl, alt: t('photos.focal.alt'), draggable: 'false'});
    const focalBox = el('div', {class: 'photo-focal', title: t('photos.focal.hint')}, image, marker);
    focalBox.addEventListener('click', (event) => {
      focal = focalFromTap(event.clientX, event.clientY, image.getBoundingClientRect());
      placeMarker();
    });
    const caption = el('input', {id: 'photo-caption', type: 'text', maxlength: 300, value: photo.caption || ''});
    const takenOn = el('input', {id: 'photo-taken', type: 'date', value: photo.takenOn || ''});
    const album = el('input', {id: 'photo-album', type: 'text', maxlength: 60, value: photo.album || '',
      list: 'photo-albums'});
    const albums = el('datalist', {id: 'photo-albums'},
      ...Array.from(new Set(photos.map((p) => p.album).filter(Boolean))).map((name) => el('option', {value: name})));
    const tags = el('input', {id: 'photo-tags', type: 'text', value: (photo.tags || []).join(', ')});
    const enabled = el('input', {id: 'photo-enabled', type: 'checkbox', checked: photo.enabled});
    const personBoxes = persons.map((person) => el('input', {type: 'checkbox', value: String(person.id),
      checked: hasPerson(photo, person.id)}));
    const message = el('p', {class: 'error-text', role: 'alert'});
    const previewImage = el('img', {class: 'photo-preview', alt: t('photos.preview.alt'), hidden: true});
    const targetSelect = el('select', {id: 'photo-preview-target'},
      el('option', {value: '', text: t('photos.preview.defaultTarget')}),
      ...targets.map((target) => el('option', {value: target.id, text: target.name})));
    const fitSelect = el('select', {id: 'photo-preview-fit'},
      el('option', {value: 'fill', text: t('photos.fit.fill')}), el('option', {value: 'fit', text: t('photos.fit.fit')}));
    let previewUrl = null;

    const body = () => ({
      version: photo.version,
      caption: caption.value,
      takenOn: takenOn.value || null,
      album: album.value,
      tags: parseTags(tags.value),
      persons: personBoxes.filter((box) => box.checked).map((box) => Number(box.value)),
      enabled: enabled.checked,
      focal
    });
    const initial = JSON.stringify(body());

    const form = el('form', {class: 'photo-edit', onsubmit: async (event) => {
      event.preventDefault();
      message.textContent = '';
      try {
        await api('PUT', `${BASE}/photos/${encodeURIComponent(photo.id)}`, body());
        editing = null;
        await reload();
      } catch (error) {
        message.textContent = error.status === 409 ? t('photos.conflict') : errorText(error);
        if (error.status === 409 && error.current) {
          Object.assign(photo, error.current);
        }
      }
    }},
    focalBox,
    el('p', {class: 'hint', text: t('photos.focal.hint')}),
    el('label', {for: 'photo-caption'}, el('span', {text: t('photos.caption')}), caption),
    el('label', {for: 'photo-taken'}, el('span', {text: t('photos.takenOn')}), takenOn),
    el('label', {for: 'photo-album'}, el('span', {text: t('photos.album')}), album), albums,
    el('label', {for: 'photo-tags'}, el('span', {text: t('photos.tags')}), tags),
    persons.length ? el('fieldset', {class: 'photo-person-boxes'}, el('legend', {text: t('photos.persons')}),
      ...persons.map((person, i) => el('label', {class: 'check'}, personBoxes[i], personBadge(person),
        el('span', {text: person.name})))) : null,
    el('label', {class: 'check', for: 'photo-enabled'}, enabled, el('span', {text: t('photos.enabled')})),
    message,
    el('div', {class: 'actions'},
      el('button', {type: 'button', class: 'link danger', text: t('common.delete'), onclick: async () => {
        if (!window.confirm(t('photos.deleteConfirm'))) {
          return;
        }
        try {
          await api('DELETE', `${BASE}/photos/${encodeURIComponent(photo.id)}`);
          editing = null;
          await reload();
        } catch (error) {
          message.textContent = errorText(error);
        }
      }}),
      el('button', {type: 'button', class: 'link', text: t('common.cancel'), onclick: () => {
        editing.close();
        editing = null;
        drawList();
      }}),
      el('button', {type: 'submit', text: t('common.save')})),
    el('div', {class: 'photo-preview-box'},
      el('h4', {text: t('photos.preview.title')}),
      el('label', {for: 'photo-preview-target'}, el('span', {text: t('photos.preview.target')}), targetSelect),
      el('label', {for: 'photo-preview-fit'}, el('span', {text: t('photos.fit')}), fitSelect),
      el('button', {type: 'button', class: 'link', text: t('photos.preview.show'), onclick: async () => {
        try {
          const {blob} = await apiBinary('GET', previewPath(photo.id, {targetId: targetSelect.value,
            fit: fitSelect.value}));
          if (previewUrl) {
            URL.revokeObjectURL(previewUrl);
          }
          previewUrl = URL.createObjectURL(blob);
          previewImage.src = previewUrl;
          previewImage.hidden = false;
        } catch (error) {
          message.textContent = errorText(error);
        }
      }}),
      el('p', {class: 'hint', text: t('photos.preview.hint')}),
      previewImage));
    card.replaceChildren(form);
    editing = {
      dirty: () => JSON.stringify(body()) !== initial,
      close: () => {
        if (previewUrl) {
          URL.revokeObjectURL(previewUrl);
        }
      }
    };
  }

  const settingsForm = el('form', {class: 'card photo-settings', onsubmit: async (event) => {
    event.preventDefault();
    const note = settingsForm.querySelector('.hint-result');
    try {
      settings = await api('PUT', BASE + '/settings', {
        maxUploadMb: Number(settingsForm.querySelector('#photo-max-mb').value),
        maxMegapixels: Number(settingsForm.querySelector('#photo-max-mp').value)});
      note.textContent = t('photos.settings.saved');
    } catch (error) {
      note.textContent = errorText(error);
    }
  }},
  el('h3', {text: t('photos.settings.title')}),
  el('label', {for: 'photo-max-mb'}, el('span', {text: t('photos.settings.maxUploadMb')}),
    el('input', {id: 'photo-max-mb', type: 'number', min: 1, max: 100, value: settings.maxUploadMb})),
  el('label', {for: 'photo-max-mp'}, el('span', {text: t('photos.settings.maxMegapixels')}),
    el('input', {id: 'photo-max-mp', type: 'number', min: 1, max: 200, value: settings.maxMegapixels})),
  el('p', {class: 'hint', text: t('photos.settings.hint')}),
  el('p', {class: 'hint hint-result', role: 'status'}),
  el('div', {class: 'actions'}, el('button', {type: 'submit', text: t('common.save')})));

  drawList();
  root.replaceChildren(el('section', {class: 'photos'},
    el('h2', {text: t('nav.photos')}),
    el('p', {class: 'hint', text: t('photos.intro')}),
    drop, list, settingsForm));
}
