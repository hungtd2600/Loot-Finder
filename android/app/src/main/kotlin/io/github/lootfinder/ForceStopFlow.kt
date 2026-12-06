package io.github.lootfinder

/** Success requires the app-details page to show Force stop disabled, not just a dialog click. */
internal class ForceStopFlow {
    enum class Action { WAIT, STOP, CONFIRM, DONE }
    private var requested=false
    private var confirmed=false
    fun observe(gameDetails:Boolean,stopEnabled:Boolean?,confirmation:Boolean):Action {
        if(requested&&confirmation) {
            if(confirmed)return Action.WAIT
            confirmed=true;return Action.CONFIRM
        }
        if(!gameDetails)return Action.WAIT
        if(stopEnabled==false)return Action.DONE
        if(stopEnabled==true&&!requested){requested=true;return Action.STOP}
        return Action.WAIT
    }
}
