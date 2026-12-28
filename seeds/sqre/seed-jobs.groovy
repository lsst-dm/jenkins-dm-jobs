freeStyleJob('seed-job') {
    // prod and dev load this same file; each has only one of these nodes
    label('manager-0 || manager-dev-0')
    scm {
        git {
            remote {
                name('origin')
                url('https://github.com/lsst-dm/jenkins-dm-jobs')
            }
            branches('main')
        }
    }
    steps {
        dsl {
            external('jobs/*.groovy')
            // Jenkins keeps a job whose jobs/*.groovy file was deleted unless
            // the seed is told otherwise. DELETE removes the job and its build
            // history; anything seeded must therefore have a file in jobs/.
            removeAction('DELETE')
        }
    }
    // Run the DSL in the Groovy sandbox as the user who clicked Build. The sandbox
    // refuses to run as SYSTEM, so only a logged-in user who may create and
    // configure jobs can seed; a webhook or timer cannot.
    configure { project ->
        project / builders / 'javaposse.jobdsl.plugin.ExecuteDslScripts' / sandbox(true)
        project / 'properties' / 'org.jenkinsci.plugins.authorizeproject.AuthorizeProjectProperty' /
            strategy(class: 'org.jenkinsci.plugins.authorizeproject.strategy.TriggeringUsersAuthorizationStrategy')
    }
}
