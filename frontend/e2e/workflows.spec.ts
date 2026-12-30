import { test, expect, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'
const facts = JSON.parse(readFileSync(new URL('./fixtures/dublin.json', import.meta.url), 'utf8'))
const place = facts.outlook.location
const other = { ...place, id: 4192205, country: 'United States', region: 'Georgia' }
const snapshot = { locationId: place.id, locationName: 'Dublin', timezone: 'Europe/Dublin', auroraStatus: 'CURRENT', cloudStatus: 'CURRENT', modelValue: 1, cloudPercent: 42, skyLevel: 'MEDIUM' }

async function setup(page: Page) {
  await page.clock.setFixedTime(new Date('2026-10-26T11:38:00Z'))
  await page.route('**/*', async route => {
    const url = new URL(route.request().url())
    if (url.pathname.startsWith('/api/')) {
      if (url.pathname === '/api/v1/locations') return route.fulfill({ json: [place, other] })
      if (url.pathname === `/api/v1/facts/${place.id}`) return route.fulfill({ json: facts })
      if (url.pathname.startsWith('/api/v1/history/')) return route.fulfill({ json: { status: 'AVAILABLE', retentionDays: 7, snapshots: [
        { ...snapshot, capturedAt: '2026-10-26T09:00:00Z' }, { ...snapshot, modelValue: 2, capturedAt: '2026-10-26T10:00:00Z' },
      ] } })
      return route.fulfill({ status: 503, json: { message: 'Fixture: source unavailable' } })
    }
    if (url.hostname !== '127.0.0.1') return route.abort()
    return route.continue()
  })
  await page.goto('/')
  await page.getByRole('button', { name: 'English', exact: true }).click()
}

async function selectDublin(page: Page) {
  const input = page.locator('.map-sidebar [role=combobox]')
  await input.fill('Dublin')
  await page.locator('.map-sidebar [role=option]').filter({ hasText: 'Ireland' }).click()
  await expect(placeDetails(page)).toBeVisible()
  await expect(input).toBeFocused()
}

// The same width as the phone layout.
const isPhone = (page: Page) => page.viewportSize()!.width <= 720

function placeDetails(page: Page) {
  return isPhone(page) ? page.locator('.map-sidebar-location-panel .night-card').first() : page.locator('#location-details')
}

/** Desktop shows every section on the page. On a phone it is opened from the menu. */
async function openSection(page: Page, title: string) {
  const heading = page.getByRole('heading', { name: title, exact: true })
  if (!isPhone(page)) return page.locator('.page-section').filter({ has: heading })
  await page.locator('.menu-button').click()
  await page.locator('.data-panel nav button').filter({ has: page.getByText(title, { exact: true }) }).click()
  await expect(heading).toBeFocused()
  return page.locator('.data-panel')
}

const threeHours = 3 * 3600000
/** Three-hour Kp periods from 26 October 2026, 12:00 UTC, retrieved at the fixed test time. */
function kpForecast(values: number[]) {
  return { retrievedAt: '2026-10-26T11:37:00Z', source: 'https://example.test', records: values.map((kp, index) => ({
    periodStart: new Date(Date.parse('2026-10-26T12:00:00Z') + index * threeHours).toISOString(), kp, type: 'PREDICTED', noaaScale: null,
    activityLevel: kp < 3 ? 'LOW' : kp < 6 ? 'MEDIUM' : 'HIGH', geomagneticStormScale: kp < 5 ? 'BELOW_G1' : 'G1',
  })) }
}

test.beforeEach(async ({ page }) => { await setup(page) })

test('choosing a place opens its details at once and keeps focus, without navigation', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', error => errors.push(error.message))
  page.on('console', message => { if (message.text().includes('same key')) errors.push(message.text()) })
  const lookups: string[] = []
  page.on('request', request => { if (request.url().includes('/api/v1/facts/')) lookups.push(request.url()) })
  await selectDublin(page)
  if (!isPhone(page)) await expect(page.locator('.map-sidebar')).toContainText('Compare nearby places')
  expect(lookups).toHaveLength(1)
  await expect(page).toHaveURL('http://127.0.0.1:4175/')
  await expect(page.locator('.map-sidebar')).toContainText('Dublin')
  if (!isPhone(page)) await expect(page.locator('#location-details')).toContainText('Dublin')
  await expect(page.locator('.map-sidebar [role=combobox]')).not.toHaveAttribute('aria-activedescendant')
  expect(errors).toEqual([])
})

test('every section has a visible title and shows its content without a click', async ({ page }) => {
  test.skip(isPhone(page), 'A phone keeps these sections in the menu.')
  await expect(page.locator('.section-group > h2')).toHaveText(['Global forecast', 'Live observations', 'History and basics'])
  await expect(page.locator('.page-section')).toHaveCount(8)
  await expect(page.locator('.page-section-title').last()).toHaveText('How to read the data')
  await expect(page.locator('details:not(.maplibregl-ctrl)')).toHaveCount(0)
  for (const section of await page.locator('.page-section').all()) {
    await expect(section.locator('.page-section-title')).toBeVisible()
    await expect(section.locator('.page-section-body')).toBeVisible()
  }
  await expect(page.locator('.map-column')).toContainText('Where activity is strongest now')
  await selectDublin(page)
  await expect(page.locator('#location-details .page-section')).toHaveCount(4)
  await expect(page.locator('#night-forecast .cloud-forecast-card')).toBeVisible()
  // Only long lists of source values stay folded.
  await expect(page.locator('details:not(.maplibregl-ctrl):not(.visual-details)')).toHaveCount(0)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width)
})

test('the place summary leads to the matching section', async ({ page }) => {
  test.skip(isPhone(page), 'A phone opens these sections in the menu panel.')
  await selectDublin(page)
  await expect(page.locator('#night-forecast .page-section-summary')).toContainText('Dark enough tonight')
  await page.getByRole('button', { name: 'View detailed forecast' }).click()
  await expect(page.locator('#night-forecast .page-section-title')).toBeFocused()
  await expect(page.locator('#night-forecast .page-section-title')).toBeInViewport()
  await page.locator('.map-sidebar').getByRole('button', { name: 'Compare nearby places' }).click()
  await expect(page.locator('#nearby-places').getByRole('button', { name: 'Find and compare' })).toBeInViewport()
  await page.locator('.map-sidebar').getByRole('button', { name: 'Add to comparison' }).click()
  await expect(page.locator('#location-comparison .comparison-row')).toContainText('Dublin')
})

test('a popular destination opens its summary directly', async ({ page }) => {
  await page.route('**/api/v1/facts/3413829', route => route.fulfill({ json: { ...facts, outlook: { ...facts.outlook, location: { ...place, id: 3413829, name: 'Reykjavik', country: 'Iceland' } } } }))
  await page.getByRole('button', { name: 'Reykjavik', exact: true }).click()
  await expect(page.locator('.map-sidebar-location-panel h2')).toHaveText('Reykjavik, Iceland')
  if (isPhone(page)) await expect(page.locator('.night-card').first()).toContainText('Clouds')
  else await expect(page.locator('.location-quick-facts')).toContainText('Cloud after dark tonight')
})

test.describe('on a phone', () => {
  test.beforeEach(({ page }) => { test.skip(!isPhone(page), 'Desktop shows the sections on the page.') })

  test('the page stays short and the specialist data is in the menu', async ({ page }) => {
    const requested = new Set<string>()
    page.on('request', request => { const { pathname } = new URL(request.url()); if (pathname.startsWith('/api/')) requested.add(pathname) })
    await page.reload()
    await expect(page.locator('.night-card h3')).toHaveText(['Tonight', 'Tomorrow night'])
    await expect(page.locator('.page-section, .section-group, .map-areas')).toHaveCount(0)
    await expect(page.locator('main')).not.toContainText('Live solar wind')
    // Data that is not on the page is not loaded either.
    expect([...requested].filter(path => /solar|regional|history|storm|camera/.test(path))).toEqual([])
    await page.locator('.menu-button').click()
    const entries = page.locator('.data-panel nav button strong')
    await expect(entries).toHaveText(['Compare with other places', 'Global aurora activity trend', 'Aurora storm forecast', 'Where activity is strongest now',
      'Aurora cameras', 'Live solar wind', 'Regional magnetic activity', 'History and observation review', 'Aurora reports over time', 'How to read the data'])
    for (const title of await entries.allInnerTexts()) {
      await page.locator('.data-panel nav button').filter({ has: page.getByText(title, { exact: true }) }).click()
      await expect(page.locator('#data-panel-title')).toHaveText(title)
      await expect(page.locator('#data-panel-title')).toBeFocused()
      expect(await page.locator('.data-panel-body').evaluate(body => body.scrollWidth - body.clientWidth)).toBe(0)
      await page.getByRole('button', { name: 'Back to the list' }).click()
    }
    await page.keyboard.press('Escape')
    await expect(page.locator('.data-panel')).toBeHidden()
    await expect(page.locator('.menu-button')).toBeFocused()
    await page.locator('.more-data-button').click()
    await expect(entries).toHaveCount(10)
    await page.locator('.data-panel-close').click()
    await expect(page.locator('.data-panel')).toBeHidden()
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width)
  })

  test('tonight and tomorrow night show strength, clouds and dark hours in plain words', async ({ page }) => {
    // Dark from 18:21 to 05:57 UTC: Kp 7 falls in the afternoon and must not count for tonight.
    await page.route('**/api/v1/kp-index', route => route.fulfill({ json: kpForecast([7, 2, 2, 5.33, 2, 2, 1, 1, 1, 1, 2, 2.67, 1, 1]) }))
    await page.reload()
    await selectDublin(page)
    const [tonight, tomorrow] = [page.locator('.night-card').nth(0), page.locator('.night-card').nth(1)]
    await expect(tonight).toContainText('Fairly high Kp 5.3')
    await expect(tonight).toContainText('18:21–05:57')
    await expect(tonight).toContainText(/Clouds.*\d+%/)
    await expect(tomorrow).toContainText('Low Kp 2.7')
    await expect(tomorrow).toContainText('18:19–05:58')
    await expect(page.locator('.nights-note')).toContainText('not your chance of seeing aurora')
  })

  test('the place card opens the detailed forecast, and a place chosen in the menu returns to the page', async ({ page }) => {
    await selectDublin(page)
    await page.getByRole('button', { name: 'View detailed forecast' }).click()
    const panel = page.locator('.data-panel')
    await expect(panel.locator('.cloud-forecast-card')).toBeVisible()
    await expect(panel.locator('.data-panel-summary')).toContainText('Dark enough tonight')
    await page.getByRole('button', { name: 'Back to the list' }).click()
    await panel.locator('nav button').filter({ hasText: 'Compare with other places' }).click()
    await panel.getByRole('button', { name: 'Add to comparison: Dublin' }).click()
    await expect(panel.locator('.comparison-row')).toContainText('Dublin')
    await panel.locator('.comparison-map').click()
    await expect(panel).toBeHidden()
    await expect(page.locator('.map-sidebar-location-panel h2')).toContainText('Dublin')
    // Once the scrolling is over, the header with the menu button is in view again.
    await expect.poll(() => page.evaluate(() => new Promise<number>(resolve => {
      const before = scrollY
      setTimeout(() => resolve(scrollY === before ? before : -1), 200)
    }))).toBe(0)
    await expect(page.locator('.menu-button')).toBeInViewport({ ratio: 1 })
  })

  test('a hint inside the menu panel is shown on top and closes on a touch elsewhere', async ({ page }) => {
    await openSection(page, 'Live solar wind')
    await page.locator('.data-panel .info-hint-icon').first().click()
    const hint = page.getByRole('tooltip')
    await expect(hint).toBeVisible()
    expect(await hint.evaluate(element => {
      const box = element.getBoundingClientRect()
      return element.contains(document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2))
    })).toBe(true)
    await page.locator('#data-panel-title').click()
    await expect(hint).toHaveCount(0)
  })
})

test('IME Enter does not select the highlighted autocomplete option', async ({ page }) => {
  const input = page.locator('.map-sidebar [role=combobox]')
  await input.fill('Dublin')
  await expect(page.locator('.map-sidebar [role=option]')).toHaveCount(2)
  await input.press('ArrowDown')
  await input.dispatchEvent('keydown', { key: 'Enter', code: 'Enter', isComposing: true, keyCode: 229 })
  await expect(page.locator('.map-sidebar [role=option]')).toHaveCount(2)
  await expect(page.locator('.map-sidebar-location-panel')).toHaveCount(0)
  await input.press('Enter')
  await expect(placeDetails(page)).toBeVisible()
})

test('assistant remembers a chosen place and retries without duplicating the question', async ({ page }) => {
  const requests: { message: string; locationId?: number; history: unknown[] }[] = []
  await page.route('**/api/v1/assistant/chat', async route => {
    requests.push(route.request().postDataJSON())
    if (requests.length === 1) return route.fulfill({ json: { answer: 'Which Dublin?', locationCandidates: [place, other] } })
    if (requests.length === 3) return route.fulfill({ status: 503, json: { code: 'ASSISTANT_UNAVAILABLE' } })
    return route.fulfill({ json: { answer: 'Source samples for the selected night.', selectedLocationId: place.id, locationCandidates: [] } })
  })
  await page.locator('.agent-button').click()
  const input = page.locator('#assistant-question')
  await input.fill('Dublin tonight?')
  await input.press('Shift+Enter')
  expect(requests).toHaveLength(0)
  await input.press('Enter')
  await page.locator('.assistant-location-choice').first().click()
  await expect(input).toBeEnabled()
  await input.fill('Tomorrow night?')
  await input.press('Enter')
  await page.locator('.assistant-retry').click()
  await expect(input).toBeEnabled()
  expect(requests).toHaveLength(4)
  expect(requests[2].locationId).toBe(place.id)
  expect(requests[3]).toEqual(requests[2])
  await expect(page.locator('.assistant-message.user')).toHaveCount(3)
})

test('assistant uses a newly chosen map place instead of pending choices', async ({ page }) => {
  const requests: { message: string; locationId?: number }[] = []
  await page.route('**/api/v1/assistant/chat', async route => {
    requests.push(route.request().postDataJSON())
    if (requests.length === 1) return route.fulfill({ json: { answer: 'Which Dublin?', locationCandidates: [place, other] } })
    return route.fulfill({ json: { answer: 'Source samples for the selected night.', selectedLocationId: place.id, locationCandidates: [] } })
  })
  await page.locator('.agent-button').click()
  const input = page.locator('#assistant-question')
  await input.fill('Dublin tonight?')
  await input.press('Enter')
  await expect(page.locator('.assistant-location-choice')).toHaveCount(2)
  await selectDublin(page)
  await input.fill('How about here?')
  await input.press('Enter')
  await expect(input).toBeEnabled()
  expect(requests).toHaveLength(2)
  expect(requests[1].locationId).toBe(place.id)
})

test('assistant answers render bold, lists and links without raw Markdown', async ({ page }) => {
  await page.route('**/api/v1/assistant/chat', route => route.fulfill({ json: {
    answer: '**Kp 5** expected.\n- 22:00: 40%\n- 23:00: 20%\nSource: [NOAA](https://www.swpc.noaa.gov/)', locationCandidates: [],
  } }))
  await page.locator('.agent-button').click()
  const input = page.locator('#assistant-question')
  await input.fill('Kp tonight?')
  await input.press('Enter')
  const answer = page.locator('.assistant-message.assistant .assistant-markdown')
  await expect(answer.locator('strong')).toHaveText('Kp 5')
  await expect(answer.locator('li')).toHaveCount(2)
  await expect(answer.locator('a')).toHaveAttribute('href', 'https://www.swpc.noaa.gov/')
  await expect(answer).not.toContainText('**')
})

test('assistant is ready to type and shows each new answer', async ({ page }) => {
  const long = Array.from({ length: 40 }, (_, line) => `Line ${line + 1}`).join('\n\n')
  let count = 0
  await page.route('**/api/v1/assistant/chat', route => route.fulfill({ json: { answer: `Answer ${++count} starts here\n\n${long}`, locationCandidates: [] } }))
  await page.locator('.agent-button').click()
  const input = page.locator('#assistant-question')
  await expect(input).toBeFocused()
  for (const turn of [1, 2]) {
    await input.fill(`Question ${turn}`)
    await input.press('Enter')
    await expect(page.getByText(`Answer ${turn} starts here`)).toBeInViewport()
    await expect(input).toBeFocused()
  }
  await page.locator('.assistant-collapse').click()
  await page.locator('.agent-button').click()
  await expect(page.getByText('Answer 2 starts here')).toBeInViewport()
})

test.describe('touch screen', () => {
  test.use({ hasTouch: true, isMobile: true })
  test('opening the assistant does not bring up the keyboard', async ({ page }) => {
    await page.locator('.agent-button').click()
    await expect(page.locator('#assistant-question')).toBeVisible()
    await expect(page.locator('#assistant-question')).not.toBeFocused()
  })
})

test('assistant choices use Simplified Chinese names on the Chinese page', async ({ page }) => {
  await page.route('**/api/v1/assistant/chat', route => route.fulfill({ json: { answer: '你指哪一个？', locationCandidates: [
    { ...place, name: '都柏林', region: '倫斯特省', subregion: '', country: '爱尔兰' }, { ...other, name: '都柏林', region: '乔治亚', subregion: '', country: '美国' },
  ] } }))
  await page.getByRole('button', { name: '简体中文', exact: true }).click()
  await page.locator('.agent-button').click()
  await page.locator('#assistant-question').fill('都柏林今晚呢？')
  await page.locator('#assistant-question').press('Enter')
  await expect(page.locator('.assistant-location-choice').first()).toHaveText('1. 都柏林, 伦斯特省, 爱尔兰')
})

test('assistant drag resize and close stay inside usable viewport', async ({ page }) => {
  await page.addStyleTag({ content: 'html { overflow-y: scroll !important; }' })
  await page.locator('.agent-button').click()
  const check = async () => {
    const bounds = await page.locator('#assistant-panel').boundingBox()
    const width = await page.evaluate(() => document.documentElement.clientWidth)
    expect(bounds!.x).toBeGreaterThanOrEqual(0)
    expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(width)
  }
  await check()
  const h = (await page.locator('.assistant-drag-handle').boundingBox())!
  await page.mouse.move(h.x + 30, h.y + 15); await page.mouse.down()
  await page.mouse.move(page.viewportSize()!.width, 160, { steps: 8 }); await page.mouse.up()
  await check()
  const r = (await page.locator('.assistant-resize-handle').boundingBox())!
  await page.mouse.move(r.x + 10, r.y + 10); await page.mouse.down()
  await page.mouse.move(0, 20, { steps: 8 }); await page.mouse.up()
  await check()
  await page.locator('.assistant-collapse').click()
  await expect(page.locator('#assistant-panel')).toHaveCount(0)
  expect(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth)).toBe(false)
})

test('history gaps preserve chart nodes and layout', async ({ page }) => {
  await openSection(page, 'History and observation review')
  const slider = page.locator('.history-timeline input[type=range]')
  await expect(slider).toBeVisible()
  const charts = page.locator('.history-plots svg')
  await expect(charts).toHaveCount(2)
  await charts.first().evaluate(node => node.setAttribute('data-original-node', 'yes'))
  const height = (await page.locator('.history-results').boundingBox())!.height
  await slider.focus()
  for (const key of ['ArrowLeft', 'ArrowLeft', 'ArrowLeft', 'ArrowLeft', 'ArrowRight']) {
    await slider.press(key)
    await expect(charts).toHaveCount(2)
    await expect(charts.first()).toHaveAttribute('data-original-node', 'yes')
    expect((await page.locator('.history-results').boundingBox())!.height).toBeCloseTo(height, 1)
  }
  await expect(page.locator('.history-results')).toContainText('No data')
})

test('a week of saved history stays inside the page', async ({ page }) => {
  await page.route('**/api/v1/history/**', route => route.fulfill({ json: { status: 'AVAILABLE', retentionDays: 7, snapshots:
    Array.from({ length: 7 }, (_, day) => ({ ...snapshot, capturedAt: `2026-10-${20 + day}T09:00:00Z` })),
  } }))
  await page.reload()
  await openSection(page, 'History and observation review')
  await expect(page.locator('.history-days button')).toHaveCount(7)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width)
})

test('timezone search supports keyboard selection and escape', async ({ page }) => {
  await openSection(page, 'Global aurora activity trend')
  await page.locator('.timezone-search-toggle').click()
  const input = page.locator('.timezone-search-panel input')
  await input.fill('Tokyo'); await input.press('Enter')
  await expect(page.locator('.kp-timezone-picker select')).toHaveValue('Asia/Tokyo')
  await page.locator('.timezone-search-toggle').click()
  await input.fill('not-a-timezone')
  await input.press('Escape')
  await expect(input).toHaveCount(0)
})

function fakeYouTubeApi(event: 'play' | 'error') {
  return `window.YT = { Player: class {
    constructor(element, options) {
      this.frame = document.createElement('iframe'); this.frame.src = 'about:blank'; element.replaceWith(this.frame)
      setTimeout(() => ${event === 'play' ? 'options.events.onStateChange({ data: 1 })' : 'options.events.onError({ data: 150 })'}, 50)
    }
    getIframe() { return this.frame }
    destroy() { this.frame.remove() }
  } }; window.onYouTubeIframeAPIReady()`
}

test('camera viewer reports a playing stream', async ({ page }) => {
  await page.route('https://www.youtube.com/iframe_api', route => route.fulfill({ contentType: 'text/javascript', body: fakeYouTubeApi('play') }))
  await openSection(page, 'Aurora cameras')
  await page.getByRole('button', { name: 'Start viewing: Churchill, Canada' }).click()
  const viewer = page.locator('.camera-viewer').first()
  await expect(viewer).toHaveAttribute('data-status', 'playing')
  await expect(viewer.locator('iframe')).toHaveAttribute('title', 'Churchill, Canada')
  await expect(page.locator('.camera-notice')).toHaveCount(0)
})

test('camera viewer explains a stream that cannot play', async ({ page }) => {
  await page.route('https://www.youtube.com/iframe_api', route => route.fulfill({ contentType: 'text/javascript', body: fakeYouTubeApi('error') }))
  await openSection(page, 'Aurora cameras')
  await page.getByRole('button', { name: 'Start viewing: Churchill, Canada' }).click()
  await expect(page.locator('.camera-viewer').first()).toHaveAttribute('data-status', 'unavailable')
  await expect(page.locator('.camera-notice')).toContainText('cannot play right now')
})

test('camera viewer falls back to the plain embed when the player API is blocked', async ({ page }) => {
  await openSection(page, 'Aurora cameras')
  await page.getByRole('button', { name: 'Start viewing: Churchill, Canada' }).click()
  const viewer = page.locator('.camera-viewer').first()
  await expect(viewer).toHaveAttribute('data-status', 'fallback')
  await expect(viewer.locator('iframe.aurora-camera-frame')).toHaveAttribute('src', /youtube-nocookie\.com\/embed\/a0i1Kg6fROg/)
})

test('background alerts subscribe with the page language and unsubscribe', async ({ page }) => {
  await page.addInitScript(() => {
    let subscription: unknown = null
    const fake = {
      endpoint: 'https://fcm.googleapis.com/fcm/send/test',
      toJSON: () => ({ endpoint: 'https://fcm.googleapis.com/fcm/send/test', keys: { p256dh: 'p', auth: 'a' } }),
      unsubscribe: async () => { subscription = null; return true },
    }
    const registration = { pushManager: { getSubscription: async () => subscription, subscribe: async () => (subscription = fake) } }
    let registered = false
    Object.defineProperty(navigator, 'serviceWorker', { value: {
      register: async () => { registered = true; return registration },
      getRegistration: async () => registered ? registration : undefined,
      ready: Promise.resolve(registration),
    } })
    Object.defineProperty(window, 'PushManager', { value: function PushManager() {} })
    Object.defineProperty(Notification, 'permission', { get: () => 'granted' })
    Notification.requestPermission = async () => 'granted'
  })
  const posts: { path: string; body: { language?: string; endpoint: string } }[] = []
  await page.route('**/api/v1/push/**', route => {
    const url = new URL(route.request().url())
    if (url.pathname === '/api/v1/push/config') return route.fulfill({ json: { enabled: true, publicKey: 'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4' } })
    posts.push({ path: url.pathname, body: route.request().postDataJSON() })
    return route.fulfill({ status: 204 })
  })
  await page.reload()
  await page.getByRole('button', { name: 'English', exact: true }).click()
  await page.getByRole('button', { name: 'Alert me after closing the page' }).click()
  await expect(page.getByRole('button', { name: 'Turn off background alerts' })).toHaveAttribute('aria-pressed', 'true')
  expect(posts[0]).toEqual({ path: '/api/v1/push/subscriptions', body: { endpoint: 'https://fcm.googleapis.com/fcm/send/test', keys: { p256dh: 'p', auth: 'a' }, language: 'en' } })
  await page.getByRole('button', { name: 'Turn off background alerts' }).click()
  await expect(page.getByRole('button', { name: 'Alert me after closing the page' })).toBeVisible()
  expect(posts.at(-1)).toEqual({ path: '/api/v1/push/unsubscribe', body: { endpoint: 'https://fcm.googleapis.com/fcm/send/test' } })
})

test('a chosen place follows the page language in every place it is shown', async ({ page }) => {
  await page.route(`**/api/v1/locations/${place.id}?language=zh`, route => route.fulfill({ json: { ...place, name: '都柏林', region: '倫斯特省', subregion: '', country: '爱尔兰' } }))
  await selectDublin(page)
  const sidebarName = page.locator('.map-sidebar-location-panel h2')
  await expect(sidebarName).toContainText('Dublin')
  await page.getByRole('button', { name: '简体中文' }).click()
  await expect(sidebarName).toHaveText('都柏林, 爱尔兰')
  if (!isPhone(page)) await expect(page.locator('#location-details-title')).toContainText('都柏林的详细预报')
  await page.getByRole('button', { name: 'English', exact: true }).click()
  await expect(sidebarName).toContainText('Dublin')
})

test('failure messages and search examples follow the page language', async ({ page }) => {
  await page.getByRole('button', { name: '简体中文' }).click()
  await expect(page.locator('.map-sidebar [role=combobox]')).toHaveAttribute('placeholder', /都柏林/)
  await openSection(page, '未来三天极光活动趋势')
  await expect(page.getByText('地磁预报暂时不可用。')).toBeVisible()
  await expect(page.getByText('The geomagnetic forecast is unavailable right now.')).toHaveCount(0)
})

test('a section that fails while the backend wakes keeps loading and fills in by itself', async ({ page }) => {
  let failing = true
  let failures = 0
  await page.route('**/api/v1/regional-activity', async route => {
    if (failing) {
      failures += 1
      return route.fulfill({ status: 503, json: { message: 'Fixture: still waking' } })
    }
    return route.fulfill({ json: { status: 'CURRENT', station: 'Fixture station', updatedAt: '2026-10-26T11:00:00Z', alert: 'green', color: '#33ff33', attribution: 'Fixture', license: 'Fixture', sourceUrl: 'https://example.test', points: [] } })
  })
  await page.reload()
  const section = await openSection(page, 'Regional magnetic activity')
  await expect.poll(() => failures).toBeGreaterThan(0)
  await expect(section.getByRole('status')).toHaveText('Loading data…')
  failing = false
  await expect(section).toContainText('Fixture station', { timeout: 15000 })
})

test('explains a long wait while the backend wakes up, then clears the message', async ({ page }) => {
  await setup(page)
  await page.route('**/api/v1/kp-index', async route => {
    await new Promise(resolve => setTimeout(resolve, 9000))
    await route.fulfill({ status: 503, json: { message: 'Fixture: source unavailable' } })
  })
  await page.reload()
  const notice = page.locator('.backend-waking-notice')
  await expect(notice).toBeVisible({ timeout: 12000 })
  await expect(notice).toBeHidden({ timeout: 5000 })
})
