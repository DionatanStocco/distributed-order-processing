import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it } from 'vitest'
import { SagaLookupPage } from './saga'

describe('Saga lookup', () => {
  it('supports keyboard navigation and announces invalid identifiers', async () => {
    render(<MemoryRouter initialEntries={['/sagas']}><Routes>
      <Route path="/sagas" element={<SagaLookupPage />} /><Route path="/sagas/:id" element={<p>Timeline</p>} />
    </Routes></MemoryRouter>)
    const user = userEvent.setup()
    await user.tab()
    expect(screen.getByLabelText('Order ID')).toHaveFocus()
    await user.type(screen.getByLabelText('Order ID'), 'invalid{Enter}')
    expect(screen.getByRole('alert')).toHaveTextContent('Enter a valid order UUID')
    await user.clear(screen.getByLabelText('Order ID'))
    await user.type(screen.getByLabelText('Order ID'), '3584824e-aa73-4939-9bf0-db21498f652b{Enter}')
    expect(await screen.findByText('Timeline')).toBeInTheDocument()
  })
})
