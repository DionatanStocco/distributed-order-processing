import { useEffect, useRef, useState } from 'react'
import { NavLink, Outlet, useLocation } from 'react-router-dom'
import { Activity, Boxes, ChevronRight, ClipboardList, CreditCard, Layers3, LayoutDashboard, Menu, Workflow, X } from 'lucide-react'

const navigation = [
  { to: '/', label: 'Overview', icon: LayoutDashboard },
  { to: '/orders', label: 'Orders', icon: ClipboardList },
  { to: '/inventory', label: 'Inventory', icon: Boxes },
  { to: '/payments', label: 'Payments', icon: CreditCard },
  { to: '/sagas', label: 'Saga monitor', icon: Workflow },
  { to: '/health', label: 'Service health', icon: Activity },
]

export function Workspace() {
  const [menuOpen, setMenuOpen] = useState(false)
  const sidebar = useRef<HTMLElement>(null)
  const toggle = useRef<HTMLButtonElement>(null)
  const main = useRef<HTMLElement>(null)
  const { pathname } = useLocation()
  useEffect(() => {
    if (!menuOpen) return
    sidebar.current?.querySelector('nav a')?.closest('a')?.focus()
    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setMenuOpen(false)
        toggle.current?.focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [menuOpen])
  function closeNavigation() {
    if (menuOpen) {
      setMenuOpen(false)
      requestAnimationFrame(() => main.current?.focus())
    }
  }
  const current = navigation.find(item => item.to === '/' ? pathname === '/' : pathname.startsWith(item.to))?.label ?? 'Workspace'
  return <div className="workspace">
    <a href="#main-content" className="skip-link">Skip to content</a>
    <aside ref={sidebar} className={`sidebar ${menuOpen ? 'sidebar-open' : ''}`} id="workspace-navigation">
      <NavLink to="/" className="brand" onClick={() => setMenuOpen(false)}>
        <span className="brand-mark"><Layers3 size={25} strokeWidth={2.2} /></span>
        <span><strong>Order Operations</strong><small>Control workspace</small></span>
      </NavLink>
      <div className="nav-caption">WORKSPACE</div>
      <nav aria-label="Main navigation">
        {navigation.map(({ to, label, icon: Icon }) => <NavLink key={to} to={to} end={to === '/'}
          className={({ isActive }) => `nav-link ${isActive ? 'active' : ''}`} onClick={closeNavigation}>
          <Icon size={19} strokeWidth={1.8} aria-hidden="true" /><span>{label}</span>
        </NavLink>)}
      </nav>
      <div className="sidebar-footer"><span className="footer-mark"><Activity size={18} /></span>
        <span><strong>Local environment</strong><small>Development workspace</small></span></div>
    </aside>
    <div className="main-column">
      <header className="topbar">
        <button ref={toggle} className="menu-toggle" aria-label={menuOpen ? 'Close navigation' : 'Open navigation'}
          aria-expanded={menuOpen} aria-controls="workspace-navigation" onClick={() => setMenuOpen(!menuOpen)}>
          {menuOpen ? <X size={21} /> : <Menu size={21} />}
        </button>
        <div className="breadcrumb"><span>Workspace</span><ChevronRight size={15} /><strong>{current}</strong></div>
        <span className="environment"><span />Local workspace</span>
      </header>
      <main ref={main} id="main-content" tabIndex={-1} className="content"><Outlet /></main>
    </div>
  </div>
}
