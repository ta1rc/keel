import { useEffect, useRef, useState } from 'react'
import * as THREE from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import { Graph, rupees } from './api'
import { label } from './ui'

type Body = { p: THREE.Vector3; v: THREE.Vector3; mesh: THREE.Mesh<THREE.SphereGeometry, THREE.MeshStandardMaterial>; name: string; tag?: THREE.Sprite }
type Link = { a: Body; b: Body; line: THREE.Line<THREE.BufferGeometry, THREE.LineBasicMaterial>; dot: THREE.Mesh; curve: THREE.QuadraticBezierCurve3; state: string; from: number; to: number; offset: number }
export type Picked = { id: number; name: string } | null

const css = (name: string) => new THREE.Color(getComputedStyle(document.documentElement).getPropertyValue(name).trim())

function textSprite(text: string, color: string) {
  const c = document.createElement('canvas')
  const g = c.getContext('2d')!
  const font = '600 40px "Manrope Variable", system-ui'
  g.font = font
  c.width = Math.ceil(g.measureText(text).width) + 16; c.height = 56
  g.font = font; g.fillStyle = color; g.textBaseline = 'middle'; g.fillText(text, 8, 28)
  const s = new THREE.Sprite(new THREE.SpriteMaterial({ map: new THREE.CanvasTexture(c), depthTest: false, transparent: true }))
  s.scale.set(c.width / 7, c.height / 7, 1)
  return s
}

/** Accounts in space, money as light travelling along the links. Drag to turn, scroll to zoom, click an account. */
export default function Network3D({ graph, picked, onPick }: { graph: Graph; picked: Picked; onPick: (p: Picked) => void }) {
  const host = useRef<HTMLDivElement>(null)
  const data = useRef({ graph, picked, version: 0 })
  const [tip, setTip] = useState('')
  const [failed, setFailed] = useState(false)
  const pick = useRef(onPick)
  pick.current = onPick
  if (data.current.graph !== graph) data.current = { ...data.current, graph, version: data.current.version + 1 }
  if (data.current.picked !== picked) data.current = { ...data.current, picked, version: data.current.version + 1 }

  useEffect(() => {
    const el = host.current!
    let renderer: THREE.WebGLRenderer
    try { renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true }) } catch { setFailed(true); return }
    renderer.setPixelRatio(Math.min(devicePixelRatio, 2))
    el.appendChild(renderer.domElement)
    const scene = new THREE.Scene()
    const camera = new THREE.PerspectiveCamera(45, 1, 1, 4000)
    camera.position.set(0, 75, 390)
    const controls = new OrbitControls(camera, renderer.domElement)
    controls.enableDamping = true; controls.minDistance = 120; controls.maxDistance = 900
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches
    controls.autoRotate = !still; controls.autoRotateSpeed = 0.55
    controls.addEventListener('start', () => { controls.autoRotate = false })
    const repaint = () => {
      bodies.forEach(b => { if (b.tag) { scene.remove(b.tag); b.tag.material.map?.dispose(); b.tag.material.dispose(); b.tag = undefined } })
      data.current = { ...data.current, version: data.current.version + 1 }
    }
    addEventListener('themechange', repaint)
    scene.add(new THREE.AmbientLight(0xffffff, 1.6))
    const sun = new THREE.DirectionalLight(0xffffff, 1.4); sun.position.set(1, 2, 3); scene.add(sun)

    const bodies = new Map<number, Body>()
    let links: Link[] = []
    let seen = -1, heat = 1, frame = 0
    const sphere = new THREE.SphereGeometry(1, 24, 16)
    const resize = () => {
      renderer.setSize(el.clientWidth, el.clientHeight, false)
      camera.aspect = el.clientWidth / el.clientHeight; camera.updateProjectionMatrix()
    }
    const watch = new ResizeObserver(resize); watch.observe(el); resize()

    function sync() {
      const { graph, picked } = data.current
      seen = data.current.version
      const flagged = new Set(graph.payments.filter(p => p.state === 'HELD').map(p => p.toAccount))
      const degree = new Map<number, number>()
      graph.payments.forEach(p => [p.fromAccount, p.toAccount].forEach(id => degree.set(id, (degree.get(id) ?? 0) + 1)))
      const near = new Set<number>(picked ? [picked.id] : [])
      graph.payments.forEach(p => { if (picked && (p.fromAccount === picked.id || p.toAccount === picked.id)) { near.add(p.fromAccount); near.add(p.toAccount) } })
      for (const n of graph.nodes) {
        let b = bodies.get(n.id)
        if (!b) {
          const i = bodies.size, y = 1 - 2 * ((i * 0.618034) % 1), r = Math.sqrt(1 - y * y), a = i * 2.399963
          const mesh = new THREE.Mesh(sphere, new THREE.MeshStandardMaterial({ roughness: 0.35, transparent: true }))
          b = { p: new THREE.Vector3(Math.cos(a) * r, y, Math.sin(a) * r).multiplyScalar(130), v: new THREE.Vector3(), mesh, name: n.name }
          mesh.userData = { id: n.id }
          bodies.set(n.id, b); scene.add(mesh); heat = 1
        }
        const color = css(flagged.has(n.id) ? '--bad' : n.kind === 'CUSTOMER' ? '--accent' : '--warn')
        b.mesh.material.color = color; b.mesh.material.emissive = color; b.mesh.material.emissiveIntensity = flagged.has(n.id) ? 0.45 : 0.12
        b.mesh.material.opacity = picked && !near.has(n.id) ? 0.18 : 1
        b.mesh.scale.setScalar(Math.min(9, 3 + (degree.get(n.id) ?? 0) / 7) * (picked?.id === n.id ? 1.5 : 1))
        const named = flagged.has(n.id) || (degree.get(n.id) ?? 0) > 12 || near.has(n.id)
        if (named && !b.tag) { b.tag = textSprite(n.name, '#' + css('--ink').getHexString()); scene.add(b.tag) }
        if (!named && b.tag) { scene.remove(b.tag); b.tag.material.map?.dispose(); b.tag.material.dispose(); b.tag = undefined }
      }
      links.forEach(l => { scene.remove(l.line, l.dot); l.line.geometry.dispose(); l.line.material.dispose() })
      links = graph.payments.flatMap((p, i) => {
        const a = bodies.get(p.fromAccount), b = bodies.get(p.toAccount)
        if (!a || !b) return []
        const hot = p.state === 'HELD', flight = p.state === 'SENDING' || p.state === 'UNKNOWN'
        const lit = !picked || p.fromAccount === picked.id || p.toAccount === picked.id
        const color = css(hot ? '--bad' : flight ? '--warn' : '--accent')
        const line = new THREE.Line(new THREE.BufferGeometry(), new THREE.LineBasicMaterial({ color, transparent: true, opacity: !lit ? 0.04 : hot || flight ? 0.95 : picked ? 0.8 : 0.22 }))
        const dot = new THREE.Mesh(sphere, new THREE.MeshBasicMaterial({ color }))
        dot.scale.setScalar(hot ? 2.2 : 1.4)
        // Only recent, held or selected payments carry a moving light, so the picture stays calm.
        dot.visible = !still && lit && (hot || flight || i < 30 || !!picked)
        scene.add(line, dot)
        return [{ a, b, line, dot, curve: new THREE.QuadraticBezierCurve3(a.p, new THREE.Vector3(), b.p), state: p.state, from: p.fromAccount, to: p.toAccount, offset: (i * 0.137) % 1 }]
      })
    }

    function settle() {
      const list = [...bodies.values()], d = new THREE.Vector3()
      for (let i = 0; i < list.length; i++) for (let j = i + 1; j < list.length; j++) {
        d.subVectors(list[i].p, list[j].p)
        const push = 1400 / Math.max(d.lengthSq(), 60)
        d.normalize().multiplyScalar(push)
        list[i].v.add(d); list[j].v.sub(d)
      }
      for (const l of links) {
        d.subVectors(l.b.p, l.a.p)
        const pull = (d.length() - 75) * 0.0025
        d.normalize().multiplyScalar(pull)
        l.a.v.add(d); l.b.v.sub(d)
      }
      for (const b of list) { b.v.addScaledVector(b.p, -0.006).multiplyScalar(0.82); b.p.addScaledVector(b.v, heat) }
      heat = Math.max(0.05, heat * 0.985)
    }

    const ray = new THREE.Raycaster(), mouse = new THREE.Vector2()
    const under = (e: PointerEvent) => {
      const r = renderer.domElement.getBoundingClientRect()
      mouse.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1)
      ray.setFromCamera(mouse, camera)
      return ray.intersectObjects([...bodies.values()].map(b => b.mesh))[0]?.object.userData.id as number | undefined
    }
    let downAt = 0, downX = 0, downY = 0
    renderer.domElement.addEventListener('pointerdown', e => { downAt = Date.now(); downX = e.clientX; downY = e.clientY })
    renderer.domElement.addEventListener('pointerup', e => {
      if (Date.now() - downAt > 400 || Math.hypot(e.clientX - downX, e.clientY - downY) > 5) return
      const id = under(e)
      pick.current(id === undefined ? null : { id, name: bodies.get(id)!.name })
      controls.autoRotate = false
    })
    renderer.domElement.addEventListener('pointermove', e => {
      const id = under(e)
      renderer.domElement.style.cursor = id === undefined ? 'grab' : 'pointer'
      if (id === undefined) return setTip('')
      const mine = data.current.graph.payments.filter(p => p.fromAccount === id || p.toAccount === id)
      const last = mine[0]
      setTip(`${bodies.get(id)!.name}: ${mine.length} recent payments${last ? `, latest ${rupees(last.amount)} ${label(last.state).toLowerCase()}` : ''}`)
    })

    const draw = (time: number) => {
      frame = requestAnimationFrame(draw)
      if (data.current.version !== seen) sync()
      for (let i = 0; i < (still ? 6 : 1); i++) settle()
      bodies.forEach(b => { b.mesh.position.copy(b.p); b.tag?.position.copy(b.p).add(new THREE.Vector3(0, b.mesh.scale.y + 7, 0)) })
      for (const l of links) {
        l.curve.v1.addVectors(l.a.p, l.b.p).multiplyScalar(0.56)
        l.line.geometry.setFromPoints(l.curve.getPoints(18))
        // A held payment's light stops half way: the money has not arrived.
        const t = (time / 2600 + l.offset) % 1
        l.curve.getPoint(l.state === 'HELD' ? Math.min(t, 0.5) : t, l.dot.position)
      }
      controls.update()
      renderer.render(scene, camera)
    }
    sync()
    for (let i = 0; i < 220; i++) settle()
    frame = requestAnimationFrame(draw)
    return () => { removeEventListener('themechange', repaint); cancelAnimationFrame(frame); watch.disconnect(); controls.dispose(); renderer.dispose(); renderer.domElement.remove() }
  }, [])

  return (
    <div className="space" ref={host} role="img" aria-label="Three dimensional graph of recent payments. The table below lists the same payments.">
      {failed && <p className="empty">3D graphics are not available in this browser. The table below shows the same payments.</p>}
      <p className="tip">{tip || 'Drag to turn, scroll to zoom, click an account'}</p>
    </div>
  )
}
