import assert from 'node:assert/strict';
import test from 'node:test';

import {
  DEFAULT_LISTING_IMAGE,
  SECONDARY_LISTING_IMAGE,
  getImageUrl,
  getListingImageFallback,
  handleListingImageError,
  prepareImageForUpload
} from './imageUtils.js';

/* Stubs the browser image APIs and records the canvas used for each photo. */
function stubImageApis(t, { width, height }) {
  const canvases = [];
  const originalDocument = globalThis.document;
  const originalCreateImageBitmap = globalThis.createImageBitmap;
  t.after(() => {
    globalThis.document = originalDocument;
    globalThis.createImageBitmap = originalCreateImageBitmap;
  });

  globalThis.createImageBitmap = async () => ({ width, height, close() {} });
  globalThis.document = {
    createElement() {
      const canvas = {
        getContext: () => ({ drawImage() {} }),
        toBlob: (done, type) => done(new Blob(['small'], { type }))
      };
      canvases.push(canvas);
      return canvas;
    }
  };
  return canvases;
}

test('large JPEG is shrunk to 1400px and keeps its name and type', async (t) => {
  const canvases = stubImageApis(t, { width: 4032, height: 3024 });
  const file = new File(['original photo'], 'room.jpg', { type: 'image/jpeg' });

  const prepared = await prepareImageForUpload(file);

  assert.equal(canvases[0].width, 1400);
  assert.equal(canvases[0].height, 1050);
  assert.equal(prepared.name, 'room.jpg');
  assert.equal(prepared.type, 'image/jpeg');
  assert.equal(await prepared.text(), 'small');
});

test('a photo is processed only once', async (t) => {
  const canvases = stubImageApis(t, { width: 4032, height: 3024 });
  const file = new File(['original photo'], 'room.jpg', { type: 'image/jpeg' });

  const [first, second] = await Promise.all([
    prepareImageForUpload(file),
    prepareImageForUpload(file)
  ]);

  assert.equal(first, second);
  assert.equal(canvases.length, 1);
});

test('small PNG, WebP and GIF files are uploaded unchanged', async (t) => {
  const canvases = stubImageApis(t, { width: 500, height: 400 });

  for (const type of ['image/png', 'image/webp', 'image/gif']) {
    const file = new File(['original'], 'plan', { type });
    assert.equal(await prepareImageForUpload(file), file);
  }
  assert.equal(canvases.length, 0);
});

test('large PNG keeps the original when the shrunk copy is not smaller', async (t) => {
  stubImageApis(t, { width: 3000, height: 2000 });
  const compact = new File(['tiny'], 'plan.png', { type: 'image/png' });
  const heavy = new File(['much larger original'], 'plan.png', { type: 'image/png' });

  assert.equal(await prepareImageForUpload(compact), compact);
  assert.equal(await (await prepareImageForUpload(heavy)).text(), 'small');
});

test('a missing file does not block later photos', async (t) => {
  stubImageApis(t, { width: 4032, height: 3024 });
  const file = new File(['original photo'], 'room.jpg', { type: 'image/jpeg' });

  assert.equal(await prepareImageForUpload(null), null);
  assert.equal(await prepareImageForUpload(undefined), undefined);
  assert.equal(await (await prepareImageForUpload(file)).text(), 'small');
});

test('a photo the browser cannot decode is uploaded unchanged', async (t) => {
  stubImageApis(t, { width: 1, height: 1 });
  globalThis.createImageBitmap = async () => { throw new Error('decode failed'); };
  const file = new File(['broken'], 'room.jpg', { type: 'image/jpeg' });

  assert.equal(await prepareImageForUpload(file), file);
});

function fakeImageEvent(src) {
  const target = {
    src,
    dataset: {},
    getAttribute() {
      return target.src;
    }
  };
  return { target };
}

test('demo assets resolve to the frontend route', () => {
  assert.equal(getImageUrl('images/demo/image1.jpg'), '/images/demo/image1.jpg');
});

test('remote URLs resolve to the local placeholder', () => {
  assert.equal(getImageUrl('https://cdn.example.com/photo.jpg'), DEFAULT_LISTING_IMAGE);
  assert.equal(getImageUrl('//cdn.example.com/photo.jpg'), DEFAULT_LISTING_IMAGE);
});

test('fallback chain tries the other demo file once', () => {
  assert.equal(getListingImageFallback('data/images/1/a.jpg', 0), DEFAULT_LISTING_IMAGE);
  assert.equal(getListingImageFallback('data/images/1/a.jpg', 1), SECONDARY_LISTING_IMAGE);
  assert.equal(getListingImageFallback('data/images/1/a.jpg', 2), null);
});

test('fallback chain handles demo files used as real images', () => {
  assert.equal(getListingImageFallback(SECONDARY_LISTING_IMAGE, 0), DEFAULT_LISTING_IMAGE);
  assert.equal(getListingImageFallback(SECONDARY_LISTING_IMAGE, 1), null);
});

test('error handler stops after two attempts', () => {
  const event = fakeImageEvent('/api/images/1/a.jpg');
  handleListingImageError(event);
  assert.equal(event.target.src, DEFAULT_LISTING_IMAGE);
  handleListingImageError(event);
  assert.equal(event.target.src, SECONDARY_LISTING_IMAGE);
  handleListingImageError(event);
  assert.equal(event.target.src, SECONDARY_LISTING_IMAGE);
});
